package org.kataphyge.core.api;

import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;

public record IdentidadePublica(
        UUID instanciaId,
        Papel papel,
        String fingerprintSha256,
        byte[] certificadoDer) {

    public IdentidadePublica {
        Objects.requireNonNull(instanciaId, "instanciaId");
        Objects.requireNonNull(papel, "papel");
        Objects.requireNonNull(fingerprintSha256, "fingerprintSha256");
        certificadoDer = Objects.requireNonNull(certificadoDer, "certificadoDer").clone();
    }

    @Override
    public byte[] certificadoDer() {
        return certificadoDer.clone();
    }

    @Override
    public boolean equals(Object outro) {
        if (this == outro) { return true; }
        if (!(outro instanceof IdentidadePublica identidade)) { return false; }
        return instanciaId.equals(identidade.instanciaId)
                && papel == identidade.papel
                && fingerprintSha256.equals(identidade.fingerprintSha256)
                && Arrays.equals(certificadoDer, identidade.certificadoDer);
    }

    @Override
    public int hashCode() {
        return 31 * Objects.hash(instanciaId, papel, fingerprintSha256)
                + Arrays.hashCode(certificadoDer);
    }
}
