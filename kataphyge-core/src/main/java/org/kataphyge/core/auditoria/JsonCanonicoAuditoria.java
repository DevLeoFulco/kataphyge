package org.kataphyge.core.auditoria;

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
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import org.kataphyge.core.api.CheckpointAuditoria;

final class JsonCanonicoAuditoria {

    private static final ObjectMapper MAPPER = JsonMapper.builder(JsonFactory.builder()
                    .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                    .build())
            .addModule(new JavaTimeModule())
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();

    private JsonCanonicoAuditoria() { }

    static byte[] camposRegistro(long seq, Instant ocorridoEm, String categoria,
            String resumoMetadados, String certificadoFingerprint, String hashAnterior)
            throws IOException {
        TreeMap<String, Object> campos = new TreeMap<>();
        campos.put("categoria", categoria);
        campos.put("certificadoFingerprint", certificadoFingerprint);
        campos.put("hashAnterior", hashAnterior);
        campos.put("ocorridoEm", ocorridoEm.toString());
        campos.put("resumoMetadados", resumoMetadados);
        campos.put("seq", seq);
        return MAPPER.writeValueAsBytes(campos);
    }

    static byte[] camposCheckpoint(CheckpointAuditoria checkpoint) throws IOException {
        TreeMap<String, Object> campos = new TreeMap<>();
        campos.put("certificadoFingerprint", checkpoint.certificadoFingerprint());
        campos.put("emitidoEm", checkpoint.emitidoEm().toString());
        campos.put("hashAtual", checkpoint.hashAtual());
        campos.put("seq", checkpoint.seq());
        return MAPPER.writeValueAsBytes(campos);
    }

    static byte[] jsonCheckpoint(CheckpointAuditoria checkpoint) throws IOException {
        return MAPPER.writeValueAsBytes(checkpoint);
    }

    static CheckpointAuditoria lerCheckpoint(byte[] jsonUtf8) throws IOException {
        if (jsonUtf8 == null || jsonUtf8.length == 0 || jsonUtf8.length > 32_768) {
            throw new IOException("Checkpoint JSON ausente ou acima do limite");
        }
        byte[] bytes = jsonUtf8.clone();
        String texto;
        try {
            texto = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException e) {
            throw new IOException("Checkpoint não está codificado em UTF-8", e);
        }
        CheckpointAuditoria checkpoint = MAPPER.readValue(texto, CheckpointAuditoria.class);
        if (!Arrays.equals(bytes, jsonCheckpoint(checkpoint))) {
            throw new IOException("Checkpoint recebido não está em JSON canônico");
        }
        return checkpoint;
    }

    static byte[] jsonCampos(Map<String, String> campos) throws IOException {
        return MAPPER.writeValueAsBytes(new TreeMap<>(campos));
    }
}
