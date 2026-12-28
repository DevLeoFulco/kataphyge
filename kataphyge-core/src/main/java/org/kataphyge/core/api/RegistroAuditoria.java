package org.kataphyge.core.api;

import java.time.Instant;
import java.util.Objects;

public record RegistroAuditoria(
        long seq,
        Instant ocorridoEm,
        String categoria,
        String resumoMetadados,
        String hashAnterior,
        String hashAtual,
        String assinaturaBase64,
        String certificadoFingerprint) {

    public RegistroAuditoria {
        if (seq < 1) { throw new IllegalArgumentException("seq deve ser positiva"); }
        Objects.requireNonNull(ocorridoEm, "ocorridoEm");
        Objects.requireNonNull(categoria, "categoria");
        Objects.requireNonNull(resumoMetadados, "resumoMetadados");
        Objects.requireNonNull(hashAnterior, "hashAnterior");
        Objects.requireNonNull(hashAtual, "hashAtual");
        Objects.requireNonNull(assinaturaBase64, "assinaturaBase64");
        Objects.requireNonNull(certificadoFingerprint, "certificadoFingerprint");
    }
}
