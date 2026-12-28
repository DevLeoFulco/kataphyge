package org.kataphyge.core.api;

import java.time.Instant;
import java.util.Objects;
import java.util.regex.Pattern;

/** Estado operacional por códigos; não admite texto livre ou dados pessoais. */
public record PayloadEstadoAcao(String codigoAcao, EstadoAcao estado, Instant atualizadoEm)
        implements PayloadEvento {

    private static final Pattern CODIGO = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");

    public PayloadEstadoAcao {
        if (codigoAcao == null || !CODIGO.matcher(codigoAcao).matches()) {
            throw new IllegalArgumentException("codigoAcao deve ser um código alfanumérico");
        }
        Objects.requireNonNull(estado, "estado");
        Objects.requireNonNull(atualizadoEm, "atualizadoEm");
    }
}
