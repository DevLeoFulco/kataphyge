package org.kataphyge.core.eventos;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.kataphyge.core.api.EnvelopeEvento;
import org.kataphyge.core.api.NivelPrevisibilidade;
import org.kataphyge.core.api.Papel;
import org.kataphyge.core.api.PayloadRiscoDetectado;
import org.kataphyge.core.api.RequisicaoReconciliacao;
import org.kataphyge.core.api.RespostaReconciliacao;
import org.kataphyge.core.api.SnapshotEstado;
import org.kataphyge.core.api.TipoEvento;
import org.kataphyge.core.api.TipoRisco;

class SerializadorEventosJacksonTest {

    private static final UUID ORIGEM_A = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID ORIGEM_B = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final Instant AGORA = Instant.parse("2026-12-27T12:00:00Z");

    private final SerializadorEventosJackson serializador = new SerializadorEventosJackson();

    @Test
    void serializacaoCanonicaEReversivelEOrdenaMapas() throws Exception {
        EnvelopeEvento evento = evento(ORIGEM_A, 1);
        byte[] serializado = serializador.serializar(evento);

        assertArrayEquals(serializado, serializador.serializar(evento));
        assertEquals(evento, serializador.desserializarEnvelope(serializado));
        String json = new String(serializado, StandardCharsets.UTF_8);
        assertEquals(json, new String(serializador.serializar(evento), StandardCharsets.UTF_8));
        org.junit.jupiter.api.Assertions.assertTrue(json.contains("\"@tipo\":\"RISCO_DETECTADO\""));
        org.junit.jupiter.api.Assertions.assertTrue(json.indexOf("\"eventId\"")
                < json.indexOf("\"expiraEm\""));
        org.junit.jupiter.api.Assertions.assertTrue(
                json.contains("\"ocorridoEm\":\"2026-12-27T12:00:00Z\""));

        SnapshotEstado a = new SnapshotEstado(AGORA,
                List.of(evento(ORIGEM_B, 2), evento(ORIGEM_A, 1)),
                Map.of(ORIGEM_B, 2L, ORIGEM_A, 1L));
        SnapshotEstado b = new SnapshotEstado(AGORA,
                List.of(evento(ORIGEM_A, 1), evento(ORIGEM_B, 2)),
                Map.of(ORIGEM_A, 1L, ORIGEM_B, 2L));
        assertArrayEquals(serializador.serializar(a), serializador.serializar(b));
        assertEquals(a, serializador.desserializarSnapshot(serializador.serializar(a)));

        RequisicaoReconciliacao requisicao =
                new RequisicaoReconciliacao(Map.of(ORIGEM_B, 2L, ORIGEM_A, 1L));
        assertEquals(requisicao, serializador.desserializarRequisicao(
                serializador.serializar(requisicao)));

        RespostaReconciliacao respostaDelta =
                RespostaReconciliacao.delta(List.of(evento(ORIGEM_A, 1)));
        assertEquals(respostaDelta, serializador.desserializarRespostaReconciliacao(
                serializador.serializar(respostaDelta)));
        RespostaReconciliacao respostaSnapshot = RespostaReconciliacao.snapshot(a);
        assertEquals(respostaSnapshot, serializador.desserializarRespostaReconciliacao(
                serializador.serializar(respostaSnapshot)));
    }

    @Test
    void rejeitaCamposExtrasVersoesIncompativeisEJsonNaoCanonico() throws Exception {
        String json = new String(serializador.serializar(evento(ORIGEM_A, 1)), StandardCharsets.UTF_8);
        String comCampoExtra = json.substring(0, json.length() - 1) + ",\"extra\":true}";
        assertThrows(IOException.class, () -> serializador.desserializarEnvelope(
                comCampoExtra.getBytes(StandardCharsets.UTF_8)));

        String versaoIncompativel = json.replace("\"schemaVersion\":\"1.0\"",
                "\"schemaVersion\":\"2.0\"");
        assertThrows(IOException.class, () -> serializador.desserializarEnvelope(
                versaoIncompativel.getBytes(StandardCharsets.UTF_8)));

        String incompatibilidadeTipoPayload = json.replace("\"tipoEvento\":\"RISCO_DETECTADO\"",
                "\"tipoEvento\":\"SIMULACAO\"");
        assertThrows(IOException.class, () -> serializador.desserializarEnvelope(
                incompatibilidadeTipoPayload.getBytes(StandardCharsets.UTF_8)));

        String naoCanonico = " " + json;
        assertThrows(IOException.class, () -> serializador.desserializarEnvelope(
                naoCanonico.getBytes(StandardCharsets.UTF_8)));

        String fusoNaoUtc = json.replace("2026-12-27T12:00:00Z", "2026-12-27T13:00:00+01:00");
        assertThrows(IOException.class, () -> serializador.desserializarEnvelope(
                fusoNaoUtc.getBytes(StandardCharsets.UTF_8)));

        assertThrows(IOException.class, () -> serializador.desserializarEnvelope(new byte[] {
            (byte) 0xc3, 0x28
        }));
    }

    @Test
    void validaSequenciaExpiracaoCoordenadasEQuarentaECincoMetros() {
        assertThrows(IllegalArgumentException.class, () -> novoEnvelope(0, AGORA.plusSeconds(1)));
        assertThrows(IllegalArgumentException.class, () -> novoEnvelope(1, AGORA));
        assertThrows(IllegalArgumentException.class, () ->
                new PayloadRiscoDetectado(TipoRisco.ALAGAMENTO, NivelPrevisibilidade.ALTA,
                        91, 0, 50, AGORA));
        assertThrows(IllegalArgumentException.class, () ->
                new PayloadRiscoDetectado(TipoRisco.ALAGAMENTO, NivelPrevisibilidade.ALTA,
                        0, 181, 50, AGORA));
        assertThrows(IllegalArgumentException.class, () ->
                new PayloadRiscoDetectado(TipoRisco.ALAGAMENTO, NivelPrevisibilidade.ALTA,
                        0, 0, 49.99, AGORA));
    }

    private static EnvelopeEvento evento(UUID origem, long sequencia) {
        return new EnvelopeEvento("1.0", UUID.nameUUIDFromBytes(
                (origem + ":" + sequencia).getBytes(StandardCharsets.UTF_8)), origem,
                Papel.BINAH, TipoEvento.RISCO_DETECTADO, sequencia, AGORA, AGORA.plusSeconds(600),
                new PayloadRiscoDetectado(TipoRisco.ALAGAMENTO, NivelPrevisibilidade.ALTA,
                        -23.55, -46.63, 350, AGORA));
    }

    private static EnvelopeEvento novoEnvelope(long sequencia, Instant expiracao) {
        return new EnvelopeEvento("1.0", UUID.randomUUID(), ORIGEM_A, Papel.BINAH,
                TipoEvento.RISCO_DETECTADO, sequencia, AGORA, expiracao,
                new PayloadRiscoDetectado(TipoRisco.ALAGAMENTO, NivelPrevisibilidade.ALTA,
                        0, 0, 50, AGORA));
    }
}
