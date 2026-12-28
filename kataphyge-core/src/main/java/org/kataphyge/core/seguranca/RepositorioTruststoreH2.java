package org.kataphyge.core.seguranca;

import java.io.IOException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.kataphyge.core.api.IdentidadePublica;
import org.kataphyge.core.api.Papel;
import org.kataphyge.core.api.PeerConfiavel;
import org.kataphyge.core.api.RepositorioTruststore;

public final class RepositorioTruststoreH2 implements RepositorioTruststore {

    private final GerenciadorIdentidadePkcs12 identidades = new GerenciadorIdentidadePkcs12();
    private Path arquivoBanco;

    @Override
    public synchronized void inicializar(Path arquivoTruststore) throws IOException {
        arquivoBanco = PermissoesArquivos.prepararArquivo(arquivoTruststore);
        try (Connection conexao = conectar()) {
            try (var comando = conexao.createStatement()) {
                comando.execute("""
                        CREATE TABLE IF NOT EXISTS peers_confiaveis (
                            instancia_id UUID PRIMARY KEY,
                            papel VARCHAR(16) NOT NULL,
                            host VARCHAR(253) NOT NULL,
                            porta INTEGER NOT NULL,
                            fingerprint_sha256 VARCHAR(95) NOT NULL UNIQUE,
                            certificado_der BLOB NOT NULL,
                            pareado_em TIMESTAMP WITH TIME ZONE NOT NULL
                        )
                        """);
                comando.execute("""
                        CREATE TABLE IF NOT EXISTS fingerprints_revogados (
                            fingerprint_sha256 VARCHAR(95) PRIMARY KEY,
                            revogado_em TIMESTAMP WITH TIME ZONE NOT NULL
                        )
                        """);
                comando.execute("CREATE INDEX IF NOT EXISTS idx_peers_papel ON peers_confiaveis(papel)");
            }
            protegerBanco();
        } catch (SQLException e) {
            throw new IOException("Não foi possível inicializar o truststore local", e);
        }
    }

    @Override
    public synchronized List<PeerConfiavel> listarPeersConfiaveis() throws IOException {
        exigirInicializado();
        try (Connection conexao = conectar();
                PreparedStatement consulta = conexao.prepareStatement("""
                        SELECT instancia_id, papel, host, porta, fingerprint_sha256, pareado_em
                        FROM peers_confiaveis ORDER BY pareado_em, instancia_id
                        """);
                ResultSet linhas = consulta.executeQuery()) {
            ArrayList<PeerConfiavel> peers = new ArrayList<>();
            while (linhas.next()) {
                peers.add(new PeerConfiavel(
                        linhas.getObject("instancia_id", UUID.class),
                        Papel.valueOf(linhas.getString("papel")),
                        linhas.getString("host"),
                        linhas.getInt("porta"),
                        linhas.getString("fingerprint_sha256"),
                        linhas.getObject("pareado_em", java.time.OffsetDateTime.class).toInstant()));
            }
            return List.copyOf(peers);
        } catch (SQLException | IllegalArgumentException e) {
            throw new IOException("Não foi possível listar peers confiáveis", e);
        }
    }

    @Override
    public synchronized IdentidadePublica iniciarPareamento(byte[] certificadoDer, Papel papelEsperado)
            throws IOException {
        exigirInicializado();
        IdentidadePublica identidade = validarPapel(certificadoDer, papelEsperado);
        if (bloqueado(identidade.fingerprintSha256())) {
            throw new IOException("Fingerprint revogado localmente; gere uma nova identidade antes de parear");
        }
        return identidade;
    }

    @Override
    public synchronized PeerConfiavel confirmarPareamento(
            byte[] certificadoDer,
            String host,
            int porta,
            Papel papelEsperado,
            String fingerprintConfirmado) throws IOException {
        IdentidadePublica identidade = iniciarPareamento(certificadoDer, papelEsperado);
        if (!normalizarFingerprint(identidade.fingerprintSha256())
                .equals(normalizarFingerprint(fingerprintConfirmado))) {
            throw new IOException("Fingerprint confirmado não corresponde ao certificado apresentado");
        }
        if (host == null || host.isBlank() || host.length() > 253
                || host.chars().anyMatch(Character::isISOControl)) {
            throw new IOException("Host do peer inválido");
        }
        if (porta < 1 || porta > 65_535) {
            throw new IOException("Porta do peer inválida");
        }
        Instant pareadoEm = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        try (Connection conexao = conectar()) {
            conexao.setAutoCommit(false);
            if (estaBloqueado(conexao, identidade.fingerprintSha256())) {
                conexao.rollback();
                throw new IOException("Fingerprint revogado localmente; o pareamento foi bloqueado");
            }
            try (PreparedStatement inserir = conexao.prepareStatement("""
                    MERGE INTO peers_confiaveis
                    (instancia_id, papel, host, porta, fingerprint_sha256, certificado_der, pareado_em)
                    KEY (instancia_id) VALUES (?, ?, ?, ?, ?, ?, ?)
                    """)) {
                inserir.setObject(1, identidade.instanciaId());
                inserir.setString(2, identidade.papel().name());
                inserir.setString(3, host);
                inserir.setInt(4, porta);
                inserir.setString(5, identidade.fingerprintSha256());
                inserir.setBytes(6, identidade.certificadoDer());
                inserir.setObject(7, java.time.OffsetDateTime.ofInstant(pareadoEm, java.time.ZoneOffset.UTC));
                inserir.executeUpdate();
            }
            conexao.commit();
            protegerBanco();
            return new PeerConfiavel(identidade.instanciaId(), papelEsperado, host, porta,
                    identidade.fingerprintSha256(), pareadoEm);
        } catch (SQLException e) {
            throw new IOException("Não foi possível persistir o pareamento do peer", e);
        }
    }

    @Override
    public synchronized boolean verificarCertificado(
            byte[] certificadoDer, UUID instanciaIdEsperada, Papel papelEsperado) throws IOException {
        exigirInicializado();
        if (papelEsperado == null) { throw new IllegalArgumentException("Papel esperado obrigatório"); }
        IdentidadePublica identidade = identidades.validarCertificado(certificadoDer);
        if (identidade.papel() != papelEsperado) { return false; }
        if (!identidade.instanciaId().equals(instanciaIdEsperada)
                || bloqueado(identidade.fingerprintSha256())) {
            return false;
        }
        try (Connection conexao = conectar();
                PreparedStatement consulta = conexao.prepareStatement("""
                        SELECT papel, fingerprint_sha256, certificado_der
                        FROM peers_confiaveis WHERE instancia_id = ?
                        """)) {
            consulta.setObject(1, instanciaIdEsperada);
            try (ResultSet linha = consulta.executeQuery()) {
                return linha.next()
                        && papelEsperado.name().equals(linha.getString("papel"))
                        && identidade.fingerprintSha256().equals(linha.getString("fingerprint_sha256"))
                        && MessageDigest.isEqual(certificadoDer, linha.getBytes("certificado_der"));
            }
        } catch (SQLException e) {
            throw new IOException("Não foi possível verificar o certificado fixado", e);
        }
    }

    @Override
    public synchronized void revogar(UUID instanciaId) throws IOException {
        exigirInicializado();
        if (instanciaId == null) { throw new IllegalArgumentException("instanciaId obrigatório"); }
        try (Connection conexao = conectar()) {
            conexao.setAutoCommit(false);
            String fingerprint = null;
            try (PreparedStatement consulta = conexao.prepareStatement(
                    "SELECT fingerprint_sha256 FROM peers_confiaveis WHERE instancia_id = ?")) {
                consulta.setObject(1, instanciaId);
                try (ResultSet linha = consulta.executeQuery()) {
                    if (linha.next()) { fingerprint = linha.getString(1); }
                }
            }
            if (fingerprint != null) {
                try (PreparedStatement inserir = conexao.prepareStatement("""
                        MERGE INTO fingerprints_revogados (fingerprint_sha256, revogado_em)
                        KEY (fingerprint_sha256) VALUES (?, ?)
                        """)) {
                    inserir.setString(1, fingerprint);
                    inserir.setObject(2, java.time.OffsetDateTime.ofInstant(
                            Instant.now(), java.time.ZoneOffset.UTC));
                    inserir.executeUpdate();
                }
            }
            try (PreparedStatement remover = conexao.prepareStatement(
                    "DELETE FROM peers_confiaveis WHERE instancia_id = ?")) {
                remover.setObject(1, instanciaId);
                remover.executeUpdate();
            }
            conexao.commit();
            protegerBanco();
        } catch (SQLException e) {
            throw new IOException("Não foi possível revogar o peer", e);
        }
    }

    @Override
    public void close() {
    }

    private IdentidadePublica validarPapel(byte[] certificadoDer, Papel papelEsperado) throws IOException {
        if (papelEsperado == null) { throw new IllegalArgumentException("Papel esperado obrigatório"); }
        IdentidadePublica identidade = identidades.validarCertificado(certificadoDer);
        if (identidade.papel() != papelEsperado) {
            throw new IOException("Papel apresentado pelo certificado diverge do papel esperado");
        }
        return identidade;
    }

    private boolean bloqueado(String fingerprint) throws IOException {
        try (Connection conexao = conectar()) {
            return estaBloqueado(conexao, fingerprint);
        } catch (SQLException e) {
            throw new IOException("Não foi possível consultar a lista de fingerprints revogados", e);
        }
    }

    private static boolean estaBloqueado(Connection conexao, String fingerprint) throws SQLException {
        try (PreparedStatement consulta = conexao.prepareStatement(
                "SELECT 1 FROM fingerprints_revogados WHERE fingerprint_sha256 = ?")) {
            consulta.setString(1, fingerprint);
            try (ResultSet resultado = consulta.executeQuery()) {
                return resultado.next();
            }
        }
    }

    private Connection conectar() throws SQLException, IOException {
        exigirInicializado();
        return DriverManager.getConnection(url(arquivoBanco));
    }

    private void exigirInicializado() throws IOException {
        if (arquivoBanco == null) {
            throw new IOException("Truststore ainda não foi inicializado");
        }
    }

    private void protegerBanco() throws IOException {
        PermissoesArquivos.protegerArquivo(arquivoBanco.resolveSibling(arquivoBanco.getFileName() + ".mv.db"));
    }

    private static String url(Path arquivo) throws IOException {
        String caminho = arquivo.toString();
        if (caminho.indexOf(';') >= 0) {
            throw new IOException("Caminho de truststore contém caractere de controle JDBC");
        }
        return "jdbc:h2:file:" + caminho + ";DB_CLOSE_ON_EXIT=FALSE";
    }

    private static String normalizarFingerprint(String fingerprint) throws IOException {
        if (fingerprint == null) { throw new IOException("Fingerprint confirmado obrigatório"); }
        String normalizado = fingerprint.replace(" ", "").replace(":", "")
                .replace("-", "").toUpperCase(Locale.ROOT);
        if (!normalizado.matches("[0-9A-F]{64}")) {
            throw new IOException("Fingerprint SHA-256 inválido");
        }
        return normalizado;
    }
}
