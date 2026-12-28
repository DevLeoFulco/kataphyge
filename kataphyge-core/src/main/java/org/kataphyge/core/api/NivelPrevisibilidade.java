package org.kataphyge.core.api;

import java.util.Arrays;
import java.util.Optional;

/** Níveis e paleta canônica de previsibilidade. */
public enum NivelPrevisibilidade {
    BAIXA("Baixa (Monitoramento)", "Baixa", "#22c55e", "rgba(34, 197, 94, 0.22)", "#f8fafc"),
    MEDIA("Média (Tendência)", "Média", "#eab308", "rgba(234, 179, 8, 0.24)", "#17212b"),
    ALTA("Alta (Iminente)", "Alta", "#ef4444", "rgba(239, 68, 68, 0.24)", "#f8fafc"),
    CONFIRMADO("Confirmado (Em curso)", "Confirmado", "#111827", "rgba(17, 24, 39, 0.34)", "#f8fafc");

    private final String rotulo;
    private final String rotuloCurto;
    private final String cor;
    private final String corPreenchimento;
    private final String corContorno;

    NivelPrevisibilidade(
            String rotulo, String rotuloCurto, String cor, String corPreenchimento, String corContorno) {
        this.rotulo = rotulo;
        this.rotuloCurto = rotuloCurto;
        this.cor = cor;
        this.corPreenchimento = corPreenchimento;
        this.corContorno = corContorno;
    }

    public String id() {
        return name();
    }

    public String cor() {
        return cor;
    }

    public String corPreenchimento() {
        return corPreenchimento;
    }

    public String corContorno() {
        return corContorno;
    }

    public String rotuloCurto() {
        return rotuloCurto;
    }

    public static Optional<NivelPrevisibilidade> porId(String id) {
        if (id == null) { return Optional.empty(); }
        return Arrays.stream(values()).filter(nivel -> nivel.name().equals(id)).findFirst();
    }

    @Override
    public String toString() {
        return rotulo;
    }
}
