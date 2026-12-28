package org.kataphyge.core.api;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record PeerConfiavel(
        UUID instanciaId,
        Papel papelEsperado,
        String host,
        int porta,
        String fingerprintSha256,
        Instant pareadoEm) {

    public PeerConfiavel {
        Objects.requireNonNull(instanciaId, "instanciaId");
        Objects.requireNonNull(papelEsperado, "papelEsperado");
        if (host == null || host.isBlank() || host.length() > 253) {
            throw new IllegalArgumentException("Host do peer inválido");
        }
        if (porta < 1 || porta > 65_535) {
            throw new IllegalArgumentException("Porta do peer inválida");
        }
        Objects.requireNonNull(fingerprintSha256, "fingerprintSha256");
        Objects.requireNonNull(pareadoEm, "pareadoEm");
    }
}
