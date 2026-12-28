package org.kataphyge.core.api;

import java.time.Instant;
import java.util.Objects;

public record PayloadRiscoDetectado(
        TipoRisco tipoRisco,
        NivelPrevisibilidade previsibilidade,
        double latitude,
        double longitude,
        double raioMetros,
        Instant detectadoEm) implements PayloadEvento {

    public PayloadRiscoDetectado {
        Objects.requireNonNull(tipoRisco, "tipoRisco");
        Objects.requireNonNull(previsibilidade, "previsibilidade");
        validarCoordenadas(latitude, longitude);
        validarRaio(raioMetros);
        Objects.requireNonNull(detectadoEm, "detectadoEm");
    }

    private static void validarCoordenadas(double latitude, double longitude) {
        if (!Double.isFinite(latitude) || latitude < -90 || latitude > 90
                || !Double.isFinite(longitude) || longitude < -180 || longitude > 180) {
            throw new IllegalArgumentException("Coordenadas fora da faixa válida");
        }
    }

    private static void validarRaio(double raioMetros) {
        if (!Double.isFinite(raioMetros) || raioMetros < 50) {
            throw new IllegalArgumentException("O raio deve ser de pelo menos 50 metros");
        }
    }
}
