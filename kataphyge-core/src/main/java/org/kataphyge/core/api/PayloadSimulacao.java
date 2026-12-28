package org.kataphyge.core.api;

import java.time.Instant;
import java.util.Objects;
import java.util.regex.Pattern;

/** Valores textuais são códigos tipados, não narrativa livre. */
public record PayloadSimulacao(
        String cenario,
        String resultado,
        double latitude,
        double longitude,
        double raioMetros,
        Instant simuladaEm) implements PayloadEvento {

    private static final Pattern CODIGO = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");

    public PayloadSimulacao {
        validarCodigo(cenario, "cenario");
        validarCodigo(resultado, "resultado");
        if (!Double.isFinite(latitude) || latitude < -90 || latitude > 90
                || !Double.isFinite(longitude) || longitude < -180 || longitude > 180) {
            throw new IllegalArgumentException("Coordenadas fora da faixa válida");
        }
        if (!Double.isFinite(raioMetros) || raioMetros < 50) {
            throw new IllegalArgumentException("O raio deve ser de pelo menos 50 metros");
        }
        Objects.requireNonNull(simuladaEm, "simuladaEm");
    }

    private static void validarCodigo(String valor, String campo) {
        if (valor == null || !CODIGO.matcher(valor).matches()) {
            throw new IllegalArgumentException(campo + " deve ser um código alfanumérico");
        }
    }
}
