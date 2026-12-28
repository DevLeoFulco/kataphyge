package org.kataphyge.core.persistencia;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.kataphyge.core.api.EnvelopeEvento;
import org.kataphyge.core.api.NivelPrevisibilidade;
import org.kataphyge.core.api.Papel;
import org.kataphyge.core.api.PayloadRiscoDetectado;
import org.kataphyge.core.api.RepositorioEventosMalha;
import org.kataphyge.core.api.RequisicaoReconciliacao;
import org.kataphyge.core.api.RespostaReconciliacao;
import org.kataphyge.core.api.SnapshotEstado;
import org.kataphyge.core.api.TipoEvento;
import org.kataphyge.core.api.TipoRisco;
import org.kataphyge.core.eventos.SerializadorEventosJackson;

class RepositorioEventosMalhaH2Test {

    private static final UUID ORIGEM = UUID.fromString("00000000-0000-0000-0000-000000000011");

    @TempDir
    Path diretorio;

    @Test
    void persisteGeometryEIndiceEspacialERefinaDistanciaGeodesica() throws Exception {
        Path banco = diretorio.resolve("eventos");
        try (RepositorioEventosMalhaH2 repositorio = abrir(banco)) {
            repositorio.registrarRecebido(evento(ORIGEM, 1, 0, 0, Instant.now().minusSeconds(1),
                    Instant.now().plusSeconds(600)));
            repositorio.registrarRecebido(evento(ORIGEM, 2, 0, 0.001, Instant.now(),
                    Instant.now().plusSeconds(600)));
            repositorio.registrarRecebido(evento(ORIGEM, 3, 0, 0.01, Instant.now(),
                    Instant.now().plusSeconds(600)));

            List<EnvelopeEvento> encontrados =
                    repositorio.consultarPorRaio(0, 0, 100, Instant.now());
            assertEquals(List.of(1L), encontrados.stream().map(EnvelopeEvento::sequenciaLocal).toList());
        }

        try (Connection conexao = DriverManager.getConnection(
                "jdbc:h2:file:" + banco.toAbsolutePath() + ";DB_CLOSE_ON_EXIT=FALSE");
                ResultSet geometria = conexao.createStatement().executeQuery("""
                        SELECT DATA_TYPE
                        FROM INFORMATION_SCHEMA.COLUMNS
                        WHERE TABLE_NAME = 'EVENTOS_MALHA' AND COLUMN_NAME = 'GEOM'
                        """)) {
            assertTrue(geometria.next());
            assertEquals("GEOMETRY", geometria.getString(1));
        }
        try (Connection conexao = DriverManager.getConnection(
                "jdbc:h2:file:" + banco.toAbsolutePath() + ";DB_CLOSE_ON_EXIT=FALSE");
                ResultSet indice = conexao.createStatement().executeQuery("""
                        SELECT INDEX_TYPE_NAME
                        FROM INFORMATION_SCHEMA.INDEXES
                        WHERE TABLE_NAME = 'EVENTOS_MALHA' AND INDEX_NAME = 'IDX_EVENTOS_GEOM'
                        """)) {
            assertTrue(indice.next());
            assertEquals("SPATIAL INDEX", indice.getString(1));
        }
    }

    @Test
    void deduplicaPorChaveEEventIdERejeitaConflitoOrdemOuExpiracao() throws Exception {
        try (RepositorioEventosMalha repositorio = abrir(diretorio.resolve("idempotencia"))) {
            Instant agora = Instant.now();
            EnvelopeEvento primeiro = evento(ORIGEM, 1, 0, 0, agora, agora.plusSeconds(600));
            repositorio.registrarRecebido(primeiro);
            repositorio.registrarRecebido(primeiro);
            assertEquals(1L, repositorio.cursoresConhecidos().get(ORIGEM));

            EnvelopeEvento conflito = evento(ORIGEM, 1, 0, 0.0001, agora, agora.plusSeconds(600));
            assertThrows(java.io.IOException.class, () -> repositorio.registrarRecebido(conflito));
            EnvelopeEvento lacuna = evento(ORIGEM, 3, 0, 0, agora, agora.plusSeconds(600));
            assertThrows(java.io.IOException.class, () -> repositorio.registrarRecebido(lacuna));
            EnvelopeEvento expirado = evento(UUID.randomUUID(), 1, 0, 0,
                    agora.minusSeconds(120), agora.minusSeconds(1));
            assertThrows(java.io.IOException.class, () -> repositorio.registrarRecebido(expirado));
        }
    }

    @Test
    void sequenciaPropriaSobreviveReaberturaEDeltaViraSnapshotAposRetencao() throws Exception {
        Path banco = diretorio.resolve("reconciliacao");
        UUID emissor = UUID.randomUUID();
        Instant agora = Instant.now();
        try (RepositorioEventosMalha repositorio = abrir(banco)) {
            EnvelopeEvento primeiro = repositorio.registrarProprio(emissor, Papel.BINAH,
                    TipoEvento.RISCO_DETECTADO, agora.minus(Duration.ofDays(31)),
                    agora.plusSeconds(86_400), risco(0, 0, agora));
            assertEquals(1, primeiro.sequenciaLocal());
            RespostaReconciliacao resposta = repositorio.gerarRespostaReconciliacao(
                    new RequisicaoReconciliacao(Map.of(emissor, 0L)), agora);
            assertTrue(resposta.ehSnapshot());

            Path receptorBanco = diretorio.resolve("receptor");
            try (RepositorioEventosMalha receptor = abrir(receptorBanco)) {
                receptor.aplicarSnapshot(resposta.snapshot());
                assertEquals(1L, receptor.cursoresConhecidos().get(emissor));
                assertEquals(1, receptor.consultarPorRaio(0, 0, 100, agora).size());
            }
        }

        try (RepositorioEventosMalha repositorio = abrir(banco)) {
            EnvelopeEvento segundo = repositorio.registrarProprio(emissor, Papel.BINAH,
                    TipoEvento.RISCO_DETECTADO, Instant.now(), Instant.now().plusSeconds(600),
                    risco(0, 0, Instant.now()));
            assertEquals(2, segundo.sequenciaLocal());
            RespostaReconciliacao delta = repositorio.gerarRespostaReconciliacao(
                    new RequisicaoReconciliacao(Map.of(emissor, 1L)), Instant.now());
            assertFalse(delta.ehSnapshot());
            assertEquals(List.of(2L),
                    delta.eventos().stream().map(EnvelopeEvento::sequenciaLocal).toList());
        }
    }

    @Test
    void aplicarSnapshotSubstituiSomenteOsCursoresRepresentados() throws Exception {
        try (RepositorioEventosMalha repositorio = abrir(diretorio.resolve("snapshot-parcial"))) {
            Instant agora = Instant.now();
            UUID outro = UUID.randomUUID();
            repositorio.registrarRecebido(evento(ORIGEM, 1, 0, 0, agora, agora.plusSeconds(600)));
            repositorio.registrarRecebido(evento(outro, 1, 0, 0.001, agora, agora.plusSeconds(600)));

            SnapshotEstado snapshot = new SnapshotEstado(agora, List.of(),
                    Map.of(ORIGEM, 1L));
            repositorio.aplicarSnapshot(snapshot);
            assertEquals(1L, repositorio.cursoresConhecidos().get(ORIGEM));
            assertEquals(1L, repositorio.cursoresConhecidos().get(outro));
            assertEquals(List.of(outro), repositorio.consultarPorRaio(0, 0, 200, agora)
                    .stream().map(EnvelopeEvento::origemInstanciaId).distinct().toList());
        }
    }

    private RepositorioEventosMalhaH2 abrir(Path banco) throws Exception {
        RepositorioEventosMalhaH2 repositorio =
                new RepositorioEventosMalhaH2(new SerializadorEventosJackson());
        repositorio.inicializar(banco);
        return repositorio;
    }

    private static EnvelopeEvento evento(
            UUID origem, long seq, double latitude, double longitude, Instant ocorreuEm, Instant expiraEm) {
        return new EnvelopeEvento("1.0", UUID.nameUUIDFromBytes(
                (origem + ":" + seq).getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                origem, Papel.BINAH, TipoEvento.RISCO_DETECTADO, seq, ocorreuEm, expiraEm,
                risco(latitude, longitude, ocorreuEm));
    }

    private static PayloadRiscoDetectado risco(double latitude, double longitude, Instant instante) {
        return new PayloadRiscoDetectado(TipoRisco.ALAGAMENTO, NivelPrevisibilidade.ALTA,
                latitude, longitude, 100, instante);
    }
}
