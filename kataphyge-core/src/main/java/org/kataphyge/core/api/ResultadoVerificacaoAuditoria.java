package org.kataphyge.core.api;

public record ResultadoVerificacaoAuditoria(
        boolean integro,
        long totalRegistros,
        long ultimoSeqValido,
        String detalheFalha) {
}
