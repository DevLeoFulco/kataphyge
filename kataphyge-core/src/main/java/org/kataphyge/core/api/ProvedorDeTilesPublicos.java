package org.kataphyge.core.api;

import java.io.IOException;
import java.util.Optional;
import java.util.ServiceLoader;

/** Acesso controlado a tiles públicos, com cache local e rede habilitável pelo operador. */
public interface ProvedorDeTilesPublicos {

    /**
     * Busca um tile XYZ no cache; só permite egress quando {@code permitirRede} é verdadeiro.
     * Retorna vazio se não houver tile em cache e a rede estiver desligada.
     */
    Optional<byte[]> obterTile(int zoom, int x, int y, boolean permitirRede) throws IOException;

    /** Carrega a implementação do core sem expor transporte HTTP à aplicação chamadora. */
    static ProvedorDeTilesPublicos carregar() {
        return ServiceLoader.load(ProvedorDeTilesPublicos.class)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Provedor público de tiles indisponível"));
    }
}
