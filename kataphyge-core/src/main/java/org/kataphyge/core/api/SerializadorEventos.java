package org.kataphyge.core.api;

import java.io.IOException;
import java.util.ServiceLoader;

/** Serialização UTF-8 canônica sem expor o mecanismo JSON utilizado. */
public interface SerializadorEventos {

    byte[] serializar(EnvelopeEvento evento) throws IOException;

    EnvelopeEvento desserializarEnvelope(byte[] jsonUtf8) throws IOException;

    byte[] serializar(SnapshotEstado snapshot) throws IOException;

    SnapshotEstado desserializarSnapshot(byte[] jsonUtf8) throws IOException;

    byte[] serializar(RequisicaoReconciliacao requisicao) throws IOException;

    RequisicaoReconciliacao desserializarRequisicao(byte[] jsonUtf8) throws IOException;

    byte[] serializar(RespostaReconciliacao resposta) throws IOException;

    RespostaReconciliacao desserializarRespostaReconciliacao(byte[] jsonUtf8) throws IOException;

    byte[] serializarPayload(PayloadEvento payload) throws IOException;

    PayloadEvento desserializarPayload(byte[] jsonUtf8, TipoEvento tipoEsperado) throws IOException;

    static SerializadorEventos carregar() {
        return ServiceLoader.load(SerializadorEventos.class)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Serializador de eventos indisponível"));
    }
}
