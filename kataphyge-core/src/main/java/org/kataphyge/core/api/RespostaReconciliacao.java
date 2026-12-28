package org.kataphyge.core.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Retorna um delta ou um snapshot completo com uma forma JSON sem campos nulos. */
public record RespostaReconciliacao(
        boolean snapshotCompleto,
        List<EnvelopeEvento> eventos,
        Map<UUID, Long> cursores,
        Instant geradoEm) {

    public RespostaReconciliacao {
        Objects.requireNonNull(eventos, "eventos");
        eventos = List.copyOf(eventos);
        cursores = SnapshotEstado.cursoresOrdenados(cursores);
        Objects.requireNonNull(geradoEm, "geradoEm");
        if (!snapshotCompleto && !cursores.isEmpty()) {
            throw new IllegalArgumentException("Resposta delta não pode conter cursores de snapshot");
        }
    }

    public static RespostaReconciliacao delta(List<EnvelopeEvento> eventos) {
        return new RespostaReconciliacao(false, eventos, Map.of(), Instant.EPOCH);
    }

    public static RespostaReconciliacao snapshot(SnapshotEstado snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        return new RespostaReconciliacao(
                true, snapshot.eventos(), snapshot.cursores(), snapshot.geradoEm());
    }

    public boolean ehSnapshot() {
        return snapshotCompleto;
    }

    public SnapshotEstado snapshot() {
        if (!snapshotCompleto) {
            throw new IllegalStateException("Resposta delta não contém snapshot");
        }
        return new SnapshotEstado(geradoEm, eventos, cursores);
    }
}
