package org.kataphyge.core.api;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;

public record SnapshotEstado(
        Instant geradoEm,
        List<EnvelopeEvento> eventos,
        Map<UUID, Long> cursores) {

    public SnapshotEstado {
        Objects.requireNonNull(geradoEm, "geradoEm");
        Objects.requireNonNull(eventos, "eventos");
        ArrayList<EnvelopeEvento> ordenados = new ArrayList<>(eventos);
        ordenados.sort(Comparator.comparing((EnvelopeEvento evento) -> evento.origemInstanciaId().toString())
                .thenComparingLong(EnvelopeEvento::sequenciaLocal));
        eventos = List.copyOf(ordenados);
        cursores = cursoresOrdenados(cursores);
    }

    static Map<UUID, Long> cursoresOrdenados(Map<UUID, Long> cursores) {
        Objects.requireNonNull(cursores, "cursores");
        TreeMap<UUID, Long> ordenados = new TreeMap<>(Comparator.comparing(UUID::toString));
        cursores.forEach((origem, sequencia) -> {
            Objects.requireNonNull(origem, "origem do cursor");
            if (sequencia == null || sequencia < 0) {
                throw new IllegalArgumentException("Cursor não pode ser negativo");
            }
            ordenados.put(origem, sequencia);
        });
        return java.util.Collections.unmodifiableMap(ordenados);
    }
}
