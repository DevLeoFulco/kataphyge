package org.kataphyge.core.api;

import java.time.Instant;
import java.util.Objects;

/** Observação efêmera; não possui identidade ou atributos de pessoa. */
public record ObservacaoFluxoBruta(double latitude, double longitude, Instant ocorridoEm) {

    public ObservacaoFluxoBruta {
        if (!Double.isFinite(latitude) || latitude < -90 || latitude > 90
                || !Double.isFinite(longitude) || longitude < -180 || longitude > 180) {
            throw new IllegalArgumentException("Coordenadas fora da faixa válida");
        }
        Objects.requireNonNull(ocorridoEm, "ocorridoEm");
    }
}
