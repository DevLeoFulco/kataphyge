package org.kataphyge.core.auditoria;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.kataphyge.core.api.CheckpointAuditoria;
import org.kataphyge.core.api.IdentidadePublica;
import org.kataphyge.core.api.Papel;
import org.kataphyge.core.api.ResultadoVerificacaoAuditoria;
import org.kataphyge.core.seguranca.GerenciadorIdentidadePkcs12;

class ServicoAuditoriaH2Test {

    private static final char[] SENHA = "Senha-forte-Kataphyge-2026!".toCharArray();

    @TempDir
    Path diretorio;

    @Test
    void encadeiaRegistrosAssinadosEExportaCheckpointCanonico() throws Exception {
        Path keystore = diretorio.resolve("gadar.p12");
        IdentidadePublica identidade = criarIdentidade(keystore);
        Path banco = diretorio.resolve("auditoria");
        try (ServicoAuditoriaH2 auditoria = iniciar(banco, keystore)) {
            auditoria.registrar("EVENTO_RECEBIDO", Map.of(
                    "papel", "BINAH", "tipoEvento", "RISCO_DETECTADO"));
            auditoria.registrar("PAREAMENTO", Map.of("peerRole", "TSAPHAH"));

            ResultadoVerificacaoAuditoria verificacao = auditoria.verificarIntegridade();
            assertTrue(verificacao.integro(), verificacao.detalheFalha());
            assertEquals(2, verificacao.totalRegistros());
            assertEquals(2, verificacao.ultimoSeqValido());
            assertEquals(2, auditoria.listarRegistros(0, 10).size());
            assertEquals(ServicoAuditoriaH2.ANCORA_GENESIS,
                    auditoria.listarRegistros(0, 1).get(0).hashAnterior());

            CheckpointAuditoria checkpoint = auditoria.gerarCheckpoint();
            byte[] json = auditoria.exportarCheckpointJson(checkpoint);
            assertEquals(checkpoint, auditoria.importarCheckpointJson(json));
            assertTrue(auditoria.verificarCheckpoint(checkpoint, identidade.certificadoDer()));
        }
    }

    @Test
    void detectaAlteracaoDeMetadadosRemocaoIntermediariaEAssinaturaQuebrada() throws Exception {
        Path keystore = diretorio.resolve("gadar.p12");
        criarIdentidade(keystore);

        Path alterado = diretorio.resolve("alterado");
        try (ServicoAuditoriaH2 auditoria = iniciar(alterado, keystore)) {
            registrarTres(auditoria);
        }
        executarSql(alterado,
                "UPDATE auditoria_imutavel SET resumo_metadados='{\"papel\":\"ALTERADO\"}' WHERE seq=2");
        try (ServicoAuditoriaH2 auditoria = iniciar(alterado, keystore)) {
            ResultadoVerificacaoAuditoria resultado = auditoria.verificarIntegridade();
            assertFalse(resultado.integro());
            assertTrue(resultado.detalheFalha().contains("seq 2"));
        }

        Path removido = diretorio.resolve("removido");
        try (ServicoAuditoriaH2 auditoria = iniciar(removido, keystore)) {
            registrarTres(auditoria);
        }
        executarSql(removido, "DELETE FROM auditoria_imutavel WHERE seq=2");
        try (ServicoAuditoriaH2 auditoria = iniciar(removido, keystore)) {
            ResultadoVerificacaoAuditoria resultado = auditoria.verificarIntegridade();
            assertFalse(resultado.integro());
            assertTrue(resultado.detalheFalha().contains("seq 3"));
        }

        Path assinaturaQuebrada = diretorio.resolve("assinatura-quebrada");
        try (ServicoAuditoriaH2 auditoria = iniciar(assinaturaQuebrada, keystore)) {
            registrarTres(auditoria);
        }
        executarSql(assinaturaQuebrada,
                "UPDATE auditoria_imutavel SET assinatura_base64='AA==' WHERE seq=2");
        try (ServicoAuditoriaH2 auditoria = iniciar(assinaturaQuebrada, keystore)) {
            ResultadoVerificacaoAuditoria resultado = auditoria.verificarIntegridade();
            assertFalse(resultado.integro());
            assertTrue(resultado.detalheFalha().contains("seq 2"));
        }
    }

    @Test
    void checkpointDetectaBancoVazioDivergenteERejeitaPiiOuSegredo() throws Exception {
        Path keystore = diretorio.resolve("gadar.p12");
        IdentidadePublica identidade = criarIdentidade(keystore);
        CheckpointAuditoria checkpoint;
        try (ServicoAuditoriaH2 auditoria = iniciar(diretorio.resolve("origem"), keystore)) {
            auditoria.registrar("ACAO_AUDITADA", Map.of("estado", "APROVADA"));
            checkpoint = auditoria.gerarCheckpoint();
            assertThrows(IllegalArgumentException.class,
                    () -> auditoria.registrar("EVENTO", Map.of("email", "pessoa@example.com")));
            assertThrows(IllegalArgumentException.class,
                    () -> auditoria.registrar("EVENTO", Map.of("observacao", "senha=valor-secreto")));
        }

        try (ServicoAuditoriaH2 substituto = iniciar(diretorio.resolve("banco-vazio"), keystore)) {
            assertFalse(substituto.verificarCheckpoint(checkpoint, identidade.certificadoDer()));
        }
    }

    private IdentidadePublica criarIdentidade(Path keystore) throws Exception {
        return new GerenciadorIdentidadePkcs12().abrirOuCriar(keystore, Papel.GADAR, senha());
    }

    private ServicoAuditoriaH2 iniciar(Path banco, Path keystore) throws Exception {
        ServicoAuditoriaH2 auditoria = new ServicoAuditoriaH2();
        auditoria.inicializar(banco, keystore, Papel.GADAR, senha());
        return auditoria;
    }

    private static void registrarTres(ServicoAuditoriaH2 auditoria) throws Exception {
        auditoria.registrar("EVENTO", Map.of("sequencia", "1"));
        auditoria.registrar("EVENTO", Map.of("sequencia", "2"));
        auditoria.registrar("EVENTO", Map.of("sequencia", "3"));
    }

    private static void executarSql(Path banco, String sql) throws Exception {
        try (var conexao = DriverManager.getConnection(
                "jdbc:h2:file:" + banco.toAbsolutePath().normalize() + ";DB_CLOSE_ON_EXIT=FALSE");
                var comando = conexao.createStatement()) {
            comando.executeUpdate(sql);
        }
    }

    private static org.kataphyge.core.api.FonteSegredoKeystore senha() {
        return () -> SENHA.clone();
    }
}
