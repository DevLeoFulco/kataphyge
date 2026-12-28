package org.kataphyge.core.api;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/** Resumo espacial e temporal agregado, sem coordenadas de observações individuais. */
public record CelulaFluxoAgregada(
        double latitude,
        double longitude,
        double tamanhoCelulaMetros,
        Instant inicioJanela,
        Instant fimJanela,
        int contagem,
        int limiarK) {

    public CelulaFluxoAgregada {
        if (!Double.isFinite(latitude) || latitude < -90 || latitude > 90
                || !Double.isFinite(longitude) || longitude < -180 || longitude > 180) {
            throw new IllegalArgumentException("Coordenadas da célula fora da faixa válida");
        }
        if (!Double.isFinite(tamanhoCelulaMetros) || tamanhoCelulaMetros < 100) {
            throw new IllegalArgumentException("A célula deve ter pelo menos 100 metros");
        }
        Objects.requireNonNull(inicioJanela, "inicioJanela");
        Objects.requireNonNull(fimJanela, "fimJanela");
        if (!fimJanela.isAfter(inicioJanela)
                || Duration.between(inicioJanela, fimJanela).getSeconds() < 60) {
            throw new IllegalArgumentException("A janela deve ter pelo menos 60 segundos");
        }
        if (limiarK < 5 || contagem < limiarK) {
            throw new IllegalArgumentException("A célula não atingiu o limiar mínimo k");
        }
    }
}
