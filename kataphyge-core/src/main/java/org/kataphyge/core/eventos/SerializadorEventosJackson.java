package org.kataphyge.core.eventos;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.kataphyge.core.api.EnvelopeEvento;
import org.kataphyge.core.api.PayloadEstadoAcao;
import org.kataphyge.core.api.PayloadEvento;
import org.kataphyge.core.api.PayloadFluxoAgregado;
import org.kataphyge.core.api.PayloadRiscoDetectado;
import org.kataphyge.core.api.PayloadSimulacao;
import org.kataphyge.core.api.RequisicaoReconciliacao;
import org.kataphyge.core.api.RespostaReconciliacao;
import org.kataphyge.core.api.SerializadorEventos;
import org.kataphyge.core.api.SnapshotEstado;
import org.kataphyge.core.api.TipoEvento;

public final class SerializadorEventosJackson implements SerializadorEventos {

    private final ObjectMapper mapper;

    public SerializadorEventosJackson() {
        JsonFactory fabrica = JsonFactory.builder()
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .build();
        mapper = JsonMapper.builder(fabrica)
                .addModule(new JavaTimeModule())
                .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
                .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .build();
        mapper.addMixIn(PayloadEvento.class, PayloadEventoMixin.class);
    }

    @Override
    public byte[] serializar(EnvelopeEvento evento) throws IOException {
        return canonico(evento);
    }

    @Override
    public EnvelopeEvento desserializarEnvelope(byte[] jsonUtf8) throws IOException {
        return lerCanonico(jsonUtf8, EnvelopeEvento.class);
    }

    @Override
    public byte[] serializar(SnapshotEstado snapshot) throws IOException {
        return canonico(snapshot);
    }

    @Override
    public SnapshotEstado desserializarSnapshot(byte[] jsonUtf8) throws IOException {
        return lerCanonico(jsonUtf8, SnapshotEstado.class);
    }

    @Override
    public byte[] serializar(RequisicaoReconciliacao requisicao) throws IOException {
        return canonico(requisicao);
    }

    @Override
    public RequisicaoReconciliacao desserializarRequisicao(byte[] jsonUtf8) throws IOException {
        return lerCanonico(jsonUtf8, RequisicaoReconciliacao.class);
    }

    @Override
    public byte[] serializar(RespostaReconciliacao resposta) throws IOException {
        return canonico(resposta);
    }

    @Override
    public RespostaReconciliacao desserializarRespostaReconciliacao(byte[] jsonUtf8) throws IOException {
        return lerCanonico(jsonUtf8, RespostaReconciliacao.class);
    }

    @Override
    public byte[] serializarPayload(PayloadEvento payload) throws IOException {
        if (payload == null) {
            throw new IOException("Payload obrigatório");
        }
        return canonico(payload);
    }

    @Override
    public PayloadEvento desserializarPayload(byte[] jsonUtf8, TipoEvento tipoEsperado) throws IOException {
        if (tipoEsperado == null) {
            throw new IOException("Tipo de evento esperado obrigatório");
        }
        PayloadEvento payload = lerCanonico(jsonUtf8, PayloadEvento.class);
        boolean compativel = switch (tipoEsperado) {
            case FLUXO_AGREGADO -> payload instanceof PayloadFluxoAgregado;
            case RISCO_DETECTADO -> payload instanceof PayloadRiscoDetectado;
            case SIMULACAO -> payload instanceof PayloadSimulacao;
            case ESTADO_ACAO -> payload instanceof PayloadEstadoAcao;
        };
        if (!compativel) {
            throw new IOException("tipoEvento incompatível com payload");
        }
        return payload;
    }

    private byte[] canonico(Object valor) throws IOException {
        return mapper.writeValueAsBytes(valor);
    }

    private <T> T lerCanonico(byte[] bytes, Class<T> tipo) throws IOException {
        byte[] entrada = bytes.clone();
        String texto;
        try {
            texto = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(entrada))
                    .toString();
        } catch (CharacterCodingException e) {
            throw new IOException("JSON de evento não é UTF-8 válido", e);
        }
        T valor = mapper.readValue(texto, tipo);
        if (!Arrays.equals(entrada, canonico(valor))) {
            throw new IOException("JSON recebido não está na representação canônica");
        }
        return valor;
    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "@tipo")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = PayloadFluxoAgregado.class, name = "FLUXO_AGREGADO"),
        @JsonSubTypes.Type(value = PayloadRiscoDetectado.class, name = "RISCO_DETECTADO"),
        @JsonSubTypes.Type(value = PayloadSimulacao.class, name = "SIMULACAO"),
        @JsonSubTypes.Type(value = PayloadEstadoAcao.class, name = "ESTADO_ACAO")
    })
    private abstract static class PayloadEventoMixin { }

}
