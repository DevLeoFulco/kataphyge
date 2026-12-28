package org.kataphyge.core.api;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/** Contagem agregada por célula e janela; não contém observações ou coordenadas individuais. */
public record PayloadFluxoAgregado(
        double latitude,
        double longitude,
        double tamanhoCelulaMetros,
        Instant inicioJanela,
        Instant fimJanela,
        int contagem) implements PayloadEvento {

    public PayloadFluxoAgregado {
        validarCoordenadas(latitude, longitude);
        if (!Double.isFinite(tamanhoCelulaMetros) || tamanhoCelulaMetros < 100) {
            throw new IllegalArgumentException("A célula agregada deve ter pelo menos 100 metros");
        }
        Objects.requireNonNull(inicioJanela, "inicioJanela");
        Objects.requireNonNull(fimJanela, "fimJanela");
        if (!fimJanela.isAfter(inicioJanela)
                || Duration.between(inicioJanela, fimJanela).getSeconds() < 60) {
            throw new IllegalArgumentException("A janela agregada deve ter pelo menos 60 segundos");
        }
        if (contagem < 5) {
            throw new IllegalArgumentException("A contagem agregada deve ser de pelo menos 5");
        }
    }

    private static void validarCoordenadas(double latitude, double longitude) {
        if (!Double.isFinite(latitude) || latitude < -90 || latitude > 90) {
            throw new IllegalArgumentException("Latitude fora da faixa válida");
        }
        if (!Double.isFinite(longitude) || longitude < -180 || longitude > 180) {
            throw new IllegalArgumentException("Longitude fora da faixa válida");
        }
    }
}
