package org.kataphyge.core.api;

import java.util.Arrays;
import java.util.Optional;

/** Catálogo canônico de riscos e de seus símbolos cartográficos. */
public enum TipoRisco {
    DESLIZAMENTO("Deslizamento", "triangulo"),
    ALAGAMENTO("Alagamento", "losango"),
    ACIDENTE_TRANSITO("Acidente de trânsito", "octogono"),
    INCENDIO_ESTRUTURAL("Incêndio / Estrutural", "chama"),
    FLUXO_CRITICO("Fluxo Crítico", "hexagono"),
    VANDALISMO("Vandalismo", "quadrado-x"),
    ASSALTO_ARMADO("Assalto a mão armada", "alvo"),
    PEQUENOS_DELITOS("Pequenos delitos", "quadrado"),
    CONFRONTO_GANGUES("Confronto entre gangues", "triangulo-invertido"),
    FURTOS("Furtos", "pentagono"),
    RISCO_QUIMICO("Risco de agente químico", "trifolio");

    private final String rotulo;
    private final String simbolo;

    TipoRisco(String rotulo, String simbolo) {
        this.rotulo = rotulo;
        this.simbolo = simbolo;
    }

    public String id() {
        return name();
    }

    public String simbolo() {
        return simbolo;
    }

    public static Optional<TipoRisco> porId(String id) {
        if (id == null) { return Optional.empty(); }
        return Arrays.stream(values()).filter(tipo -> tipo.name().equals(id)).findFirst();
    }

    @Override
    public String toString() {
        return rotulo;
    }
}
