package org.kataphyge.core.api;

import java.time.Instant;
import java.util.Objects;

public record CheckpointAuditoria(
        long seq,
        String hashAtual,
        Instant emitidoEm,
        String assinaturaBase64,
        String certificadoFingerprint) {

    public CheckpointAuditoria {
        if (seq < 0) { throw new IllegalArgumentException("seq não pode ser negativo"); }
        Objects.requireNonNull(hashAtual, "hashAtual");
        Objects.requireNonNull(emitidoEm, "emitidoEm");
        Objects.requireNonNull(assinaturaBase64, "assinaturaBase64");
        Objects.requireNonNull(certificadoFingerprint, "certificadoFingerprint");
    }
}
