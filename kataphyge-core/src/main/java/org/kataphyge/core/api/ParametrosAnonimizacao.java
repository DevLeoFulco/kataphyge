package org.kataphyge.core.api;

public record ParametrosAnonimizacao(double tamanhoCelulaMetros, long janelaSegundos, int limiarK) {

    public ParametrosAnonimizacao {
        if (!Double.isFinite(tamanhoCelulaMetros) || tamanhoCelulaMetros < 100) {
            throw new IllegalArgumentException("A célula deve ter pelo menos 100 metros");
        }
        if (janelaSegundos < 60) {
            throw new IllegalArgumentException("A janela deve ter pelo menos 60 segundos");
        }
        if (limiarK < 5) {
            throw new IllegalArgumentException("O limiar k deve ser pelo menos 5");
        }
    }
}
