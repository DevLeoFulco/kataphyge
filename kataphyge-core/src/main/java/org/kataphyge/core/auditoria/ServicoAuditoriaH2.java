package org.kataphyge.core.auditoria;

import java.io.IOException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.Objects;
import java.util.regex.Pattern;
import org.kataphyge.core.api.CheckpointAuditoria;
import org.kataphyge.core.api.FonteSegredoKeystore;
import org.kataphyge.core.api.IdentidadePublica;
import org.kataphyge.core.api.Papel;
import org.kataphyge.core.api.RegistroAuditoria;
import org.kataphyge.core.api.ResultadoVerificacaoAuditoria;
import org.kataphyge.core.api.ServicoAuditoria;
import org.kataphyge.core.lgpd.SanitizadorLgpdPadrao;
import org.kataphyge.core.seguranca.CertificadoInstancia;
import org.kataphyge.core.seguranca.ContextoIdentidade;
import org.kataphyge.core.seguranca.GerenciadorIdentidadePkcs12;
import org.kataphyge.core.seguranca.PermissoesArquivos;

public final class ServicoAuditoriaH2 implements ServicoAuditoria {

    static final String ANCORA_GENESIS = sha256Texto("KATAPHYGE-AUDITORIA-GENESIS-V1");
    private static final int LIMITE_METADADOS = 4_096;
    private static final int LIMITE_PAGINA = 10_000;
    private static final Pattern CODIGO = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");
    private static final Pattern CAMPO_SENSIVEL = Pattern.compile(
            "(?i).*(nome|cpf|rg|email|telefone|phone|placa|imei|mac|password|senha|secret|token|"
                    + "private|chave|credential|user.?id|device.?id|address|birth.?date|dob).*");
    private static final Pattern SEGREDO_EXPLICITO = Pattern.compile(
            "(?i)(password|senha|secret|token|authorization|bearer|private\\s*key)\\s*[:=]|"
                    + "-----BEGIN (EC |RSA |OPENSSH )?PRIVATE KEY-----");

    private final GerenciadorIdentidadePkcs12 identidades = new GerenciadorIdentidadePkcs12();
    private final SanitizadorLgpdPadrao sanitizador = new SanitizadorLgpdPadrao();
    private Path arquivoBanco;
    private Path arquivoKeystore;
    private FonteSegredoKeystore fonteSegredo;
    private ContextoIdentidade contexto;

    @Override
    public synchronized void inicializar(
            Path caminhoBanco,
            Path caminhoKeystore,
            Papel papel,
            FonteSegredoKeystore fonte) throws IOException {
        if (papel != Papel.GADAR) {
            throw new IOException("A cadeia de auditoria imutável pertence exclusivamente ao Gadar");
        }
        arquivoBanco = PermissoesArquivos.prepararArquivo(caminhoBanco);
        arquivoKeystore = caminhoKeystore.toAbsolutePath().normalize();
        fonteSegredo = Objects.requireNonNull(fonte, "fonteSegredo");
        contexto = identidades.abrirContexto(arquivoKeystore, papel, fonteSegredo);
        criarSchema();
    }

    @Override
    public synchronized RegistroAuditoria registrar(
            String categoria, Map<String, String> metadadosEstruturados) throws IOException {
        exigirInicializado();
        if (categoria == null || !CODIGO.matcher(categoria).matches()) {
            throw new IOException("Categoria de auditoria deve ser um código controlado");
        }
        String resumo = canonicalizarMetadados(metadadosEstruturados);
        if (resumo.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > LIMITE_METADADOS) {
            throw new IOException("Metadados de auditoria excedem 4 KB");
        }
        ResultadoVerificacaoAuditoria anterior = verificarIntegridade();
        if (!anterior.integro()) {
            throw new IOException("Gravação bloqueada: cadeia adulterada em " + anterior.detalheFalha());
        }
        long seq = anterior.totalRegistros() + 1;
        String hashAnterior = anterior.totalRegistros() == 0
                ? ANCORA_GENESIS : obterHashTip();
        Instant ocorridoEm = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        String fingerprint = contexto.identidade().fingerprintSha256();
        byte[] representacao = JsonCanonicoAuditoria.camposRegistro(
                seq, ocorridoEm, categoria, resumo, fingerprint, hashAnterior);
        String hashAtual = sha256(representacao);
        byte[] assinatura = contexto.assinador().assinar(bytesHex(hashAtual));
        String assinaturaBase64 = Base64.getEncoder().encodeToString(assinatura);
        RegistroAuditoria registro = new RegistroAuditoria(seq, ocorridoEm, categoria, resumo,
                hashAnterior, hashAtual, assinaturaBase64, fingerprint);

        try (Connection conexao = conectar();
                PreparedStatement inserir = conexao.prepareStatement("""
                        INSERT INTO auditoria_imutavel
                        (seq, ocorrido_em, categoria, resumo_metadados, certificado_fingerprint,
                         hash_anterior, hash_atual, assinatura_base64, certificado_der)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """)) {
            inserir.setLong(1, registro.seq());
            inserir.setObject(2, OffsetDateTime.ofInstant(registro.ocorridoEm(), ZoneOffset.UTC));
            inserir.setString(3, registro.categoria());
            inserir.setString(4, registro.resumoMetadados());
            inserir.setString(5, registro.certificadoFingerprint());
            inserir.setString(6, registro.hashAnterior());
            inserir.setString(7, registro.hashAtual());
            inserir.setString(8, registro.assinaturaBase64());
            inserir.setBytes(9, contexto.identidade().certificadoDer());
            inserir.executeUpdate();
            protegerBanco();
            return registro;
        } catch (SQLException e) {
            throw new IOException("Não foi possível acrescentar registro à auditoria", e);
        }
    }

    @Override
    public synchronized ResultadoVerificacaoAuditoria verificarIntegridade() throws IOException {
        exigirInicializado();
        try (Connection conexao = conectar()) {
            long total = contar(conexao);
            long esperado = 1;
            long ultimoValido = 0;
            String hashAnterior = ANCORA_GENESIS;
            try (PreparedStatement consulta = conexao.prepareStatement("""
                    SELECT seq, ocorrido_em, categoria, resumo_metadados, certificado_fingerprint,
                           hash_anterior, hash_atual, assinatura_base64, certificado_der
                    FROM auditoria_imutavel ORDER BY seq
                    """);
                    ResultSet linhas = consulta.executeQuery()) {
                while (linhas.next()) {
                    long seq = linhas.getLong("seq");
                    if (seq != esperado) {
                        return falha(total, ultimoValido, seq,
                                "sequência esperada " + esperado + ", encontrada " + seq);
                    }
                    String anterior = linhas.getString("hash_anterior");
                    if (!hashAnterior.equals(anterior)) {
                        return falha(total, ultimoValido, seq, "hashAnterior divergente");
                    }
                    Instant ocorridoEm = linhas.getObject("ocorrido_em", OffsetDateTime.class).toInstant();
                    String categoria = linhas.getString("categoria");
                    String resumo = linhas.getString("resumo_metadados");
                    String fingerprint = linhas.getString("certificado_fingerprint");
                    String hashAtual = linhas.getString("hash_atual");
                    String assinaturaBase64 = linhas.getString("assinatura_base64");
                    byte[] certificadoDer = linhas.getBytes("certificado_der");
                    try {
                        IdentidadePublica identidade = CertificadoInstancia.validarHistorico(certificadoDer);
                        if (identidade.papel() != Papel.GADAR
                                || !identidade.fingerprintSha256().equals(fingerprint)) {
                            return falha(total, ultimoValido, seq, "certificadoFingerprint divergente");
                        }
                        byte[] representacao = JsonCanonicoAuditoria.camposRegistro(
                                seq, ocorridoEm, categoria, resumo, fingerprint, anterior);
                        byte[] hashCalculado = digest(representacao);
                        if (!HexFormat.of().withUpperCase().formatHex(hashCalculado).equals(hashAtual)) {
                            return falha(total, ultimoValido, seq, "hashAtual divergente");
                        }
                        byte[] assinatura = Base64.getDecoder().decode(assinaturaBase64);
                        X509Certificate cert = certificado(certificadoDer);
                        if (!CertificadoInstancia.verificarAssinatura(hashCalculado, assinatura,
                                cert.getPublicKey())) {
                            return falha(total, ultimoValido, seq, "assinatura ECDSA inválida");
                        }
                    } catch (IOException | IllegalArgumentException e) {
                        return falha(total, ultimoValido, seq, "registro inválido: " + e.getMessage());
                    }
                    hashAnterior = hashAtual;
                    ultimoValido = seq;
                    esperado++;
                }
            }
            return new ResultadoVerificacaoAuditoria(true, total, ultimoValido, "");
        } catch (SQLException e) {
            throw new IOException("Não foi possível percorrer a cadeia de auditoria", e);
        }
    }

    @Override
    public synchronized List<RegistroAuditoria> listarRegistros(long depoisDeSeq, int limite)
            throws IOException {
        exigirInicializado();
        if (depoisDeSeq < 0 || limite < 1 || limite > LIMITE_PAGINA) {
            throw new IllegalArgumentException("Cursor/limite de auditoria inválido");
        }
        try (Connection conexao = conectar();
                PreparedStatement consulta = conexao.prepareStatement("""
                        SELECT seq, ocorrido_em, categoria, resumo_metadados, hash_anterior,
                               hash_atual, assinatura_base64, certificado_fingerprint
                        FROM auditoria_imutavel WHERE seq > ? ORDER BY seq FETCH FIRST ? ROWS ONLY
                        """)) {
            consulta.setLong(1, depoisDeSeq);
            consulta.setInt(2, limite);
            try (ResultSet linhas = consulta.executeQuery()) {
                ArrayList<RegistroAuditoria> registros = new ArrayList<>();
                while (linhas.next()) {
                    registros.add(new RegistroAuditoria(
                            linhas.getLong("seq"),
                            linhas.getObject("ocorrido_em", OffsetDateTime.class).toInstant(),
                            linhas.getString("categoria"),
                            linhas.getString("resumo_metadados"),
                            linhas.getString("hash_anterior"),
                            linhas.getString("hash_atual"),
                            linhas.getString("assinatura_base64"),
                            linhas.getString("certificado_fingerprint")));
                }
                return List.copyOf(registros);
            }
        } catch (SQLException e) {
            throw new IOException("Não foi possível listar registros da auditoria", e);
        }
    }

    @Override
    public synchronized CheckpointAuditoria gerarCheckpoint() throws IOException {
        exigirIntegridadeParaAssinar();
        long seq;
        String hash;
        try (Connection conexao = conectar();
                PreparedStatement consulta = conexao.prepareStatement(
                        "SELECT seq, hash_atual FROM auditoria_imutavel ORDER BY seq DESC FETCH FIRST 1 ROW ONLY");
                ResultSet linha = consulta.executeQuery()) {
            if (linha.next()) {
                seq = linha.getLong("seq");
                hash = linha.getString("hash_atual");
            } else {
                seq = 0;
                hash = ANCORA_GENESIS;
            }
        } catch (SQLException e) {
            throw new IOException("Não foi possível obter o estado da auditoria para checkpoint", e);
        }
        CheckpointAuditoria semAssinatura = new CheckpointAuditoria(
                seq, hash, Instant.now(), "", contexto.identidade().fingerprintSha256());
        byte[] assinatura = contexto.assinador().assinar(
                JsonCanonicoAuditoria.camposCheckpoint(semAssinatura));
        return new CheckpointAuditoria(seq, hash, semAssinatura.emitidoEm(),
                Base64.getEncoder().encodeToString(assinatura), semAssinatura.certificadoFingerprint());
    }

    @Override
    public synchronized boolean verificarCheckpoint(
            CheckpointAuditoria checkpoint, byte[] certificadoDer) throws IOException {
        exigirInicializado();
        if (checkpoint == null || certificadoDer == null) { return false; }
        IdentidadePublica identidade;
        try {
            identidade = CertificadoInstancia.validarHistorico(certificadoDer);
        } catch (IOException e) {
            return false;
        }
        if (identidade.papel() != Papel.GADAR
                || !identidade.fingerprintSha256().equals(checkpoint.certificadoFingerprint())) {
            return false;
        }
        byte[] assinatura;
        try {
            assinatura = Base64.getDecoder().decode(checkpoint.assinaturaBase64());
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (!CertificadoInstancia.verificarAssinatura(
                JsonCanonicoAuditoria.camposCheckpoint(checkpoint), assinatura,
                certificado(certificadoDer).getPublicKey())) {
            return false;
        }
        ResultadoVerificacaoAuditoria integridade = verificarIntegridade();
        if (!integridade.integro()) { return false; }
        long seqAtual;
        String hashAtual;
        try (Connection conexao = conectar();
                PreparedStatement consulta = conexao.prepareStatement(
                        "SELECT seq, hash_atual FROM auditoria_imutavel ORDER BY seq DESC FETCH FIRST 1 ROW ONLY");
                ResultSet linha = consulta.executeQuery()) {
            if (linha.next()) {
                seqAtual = linha.getLong("seq");
                hashAtual = linha.getString("hash_atual");
            } else {
                seqAtual = 0;
                hashAtual = ANCORA_GENESIS;
            }
        } catch (SQLException e) {
            throw new IOException("Não foi possível comparar o checkpoint com a cadeia local", e);
        }
        return checkpoint.seq() == seqAtual && checkpoint.hashAtual().equals(hashAtual);
    }

    @Override
    public byte[] exportarCheckpointJson(CheckpointAuditoria checkpoint) throws IOException {
        Objects.requireNonNull(checkpoint, "checkpoint");
        return JsonCanonicoAuditoria.jsonCheckpoint(checkpoint);
    }

    @Override
    public CheckpointAuditoria importarCheckpointJson(byte[] jsonUtf8) throws IOException {
        return JsonCanonicoAuditoria.lerCheckpoint(jsonUtf8);
    }

    @Override
    public synchronized void close() {
        contexto = null;
        fonteSegredo = null;
        arquivoBanco = null;
        arquivoKeystore = null;
    }

    private void criarSchema() throws IOException {
        try (Connection conexao = conectar();
                var comando = conexao.createStatement()) {
            comando.execute("""
                    CREATE TABLE IF NOT EXISTS auditoria_imutavel (
                        seq BIGINT PRIMARY KEY,
                        ocorrido_em TIMESTAMP WITH TIME ZONE NOT NULL,
                        categoria VARCHAR(64) NOT NULL,
                        resumo_metadados VARCHAR(4096) NOT NULL,
                        certificado_fingerprint VARCHAR(95) NOT NULL,
                        hash_anterior CHAR(64) NOT NULL,
                        hash_atual CHAR(64) NOT NULL,
                        assinatura_base64 VARCHAR(256) NOT NULL,
                        certificado_der BLOB NOT NULL
                    )
                    """);
            comando.execute("CREATE INDEX IF NOT EXISTS idx_auditoria_ocorrido_em ON auditoria_imutavel(ocorrido_em)");
            comando.execute("CREATE INDEX IF NOT EXISTS idx_auditoria_categoria ON auditoria_imutavel(categoria)");
            protegerBanco();
        } catch (SQLException e) {
            throw new IOException("Não foi possível criar o armazenamento de auditoria H2", e);
        }
    }

    private String canonicalizarMetadados(Map<String, String> entrada) throws IOException {
        Objects.requireNonNull(entrada, "metadadosEstruturados");
        TreeMap<String, String> metadados = new TreeMap<>();
        entrada.forEach((campo, valor) -> {
            if (campo == null || !campo.matches("[A-Za-z][A-Za-z0-9_]{0,63}")
                    || CAMPO_SENSIVEL.matcher(campo).matches()
                    || campo.toLowerCase(java.util.Locale.ROOT).startsWith("ip")
                    || campo.toLowerCase(java.util.Locale.ROOT).startsWith("endereco")) {
                throw new IllegalArgumentException("Campo de auditoria pode conter PII/segredo");
            }
            if (valor == null || SEGREDO_EXPLICITO.matcher(valor).find()) {
                throw new IllegalArgumentException("Metadado de auditoria contém segredo explícito");
            }
            metadados.put(campo, valor);
        });
        Map<String, String> saneados = sanitizador.sanitizarCampos(metadados, metadados.keySet());
        try {
            return new String(JsonCanonicoAuditoria.jsonCampos(saneados),
                    java.nio.charset.StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new IOException("Metadados de auditoria inválidos", e);
        }
    }

    private void exigirIntegridadeParaAssinar() throws IOException {
        ResultadoVerificacaoAuditoria integridade = verificarIntegridade();
        if (!integridade.integro()) {
            throw new IOException("Operação bloqueada: cadeia adulterada em " + integridade.detalheFalha());
        }
    }

    private String obterHashTip() throws IOException {
        try (Connection conexao = conectar();
                PreparedStatement consulta = conexao.prepareStatement(
                        "SELECT hash_atual FROM auditoria_imutavel ORDER BY seq DESC FETCH FIRST 1 ROW ONLY");
                ResultSet linha = consulta.executeQuery()) {
            if (!linha.next()) { return ANCORA_GENESIS; }
            return linha.getString(1);
        } catch (SQLException e) {
            throw new IOException("Não foi possível obter o hash anterior da auditoria", e);
        }
    }

    private static long contar(Connection conexao) throws SQLException {
        try (PreparedStatement consulta = conexao.prepareStatement("SELECT COUNT(*) FROM auditoria_imutavel");
                ResultSet linha = consulta.executeQuery()) {
            linha.next();
            return linha.getLong(1);
        }
    }

    private static ResultadoVerificacaoAuditoria falha(
            long total, long ultimoValido, long seq, String detalhe) {
        return new ResultadoVerificacaoAuditoria(
                false, total, ultimoValido, "seq " + seq + ": " + detalhe);
    }

    private static String sha256Texto(String texto) {
        try {
            return HexFormat.of().withUpperCase().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(
                            texto.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static byte[] digest(byte[] conteudo) throws IOException {
        try {
            return MessageDigest.getInstance("SHA-256").digest(conteudo);
        } catch (java.security.GeneralSecurityException e) {
            throw new IOException("SHA-256 indisponível", e);
        }
    }

    private static String sha256(byte[] conteudo) throws IOException {
        return HexFormat.of().withUpperCase().formatHex(digest(conteudo));
    }

    private static byte[] bytesHex(String hex) {
        return HexFormat.of().parseHex(hex);
    }

    private static X509Certificate certificado(byte[] der) throws IOException {
        try {
            return (X509Certificate) CertificateFactory.getInstance("X.509")
                    .generateCertificate(new java.io.ByteArrayInputStream(der));
        } catch (CertificateException e) {
            throw new IOException("Certificado de auditoria inválido", e);
        }
    }

    private Connection conectar() throws SQLException, IOException {
        exigirInicializado();
        String caminho = arquivoBanco.toString();
        if (caminho.indexOf(';') >= 0) {
            throw new IOException("Caminho do banco contém caractere de controle JDBC");
        }
        return DriverManager.getConnection("jdbc:h2:file:" + caminho + ";DB_CLOSE_ON_EXIT=FALSE");
    }

    private void exigirInicializado() throws IOException {
        if (arquivoBanco == null || arquivoKeystore == null || contexto == null || fonteSegredo == null) {
            throw new IOException("Serviço de auditoria ainda não foi inicializado");
        }
    }

    private void protegerBanco() throws IOException {
        PermissoesArquivos.protegerArquivo(
                arquivoBanco.resolveSibling(arquivoBanco.getFileName() + ".mv.db"));
    }
}
