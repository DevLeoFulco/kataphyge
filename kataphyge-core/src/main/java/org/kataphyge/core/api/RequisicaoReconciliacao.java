package org.kataphyge.core.api;

import java.util.Map;
import java.util.UUID;

public record RequisicaoReconciliacao(Map<UUID, Long> cursoresConhecidos) {

    public RequisicaoReconciliacao {
        cursoresConhecidos = SnapshotEstado.cursoresOrdenados(cursoresConhecidos);
    }
}
