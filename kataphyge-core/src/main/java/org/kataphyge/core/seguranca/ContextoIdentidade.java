package org.kataphyge.core.seguranca;

import java.util.Objects;
import javax.net.ssl.KeyManager;
import org.kataphyge.core.api.IdentidadePublica;

public record ContextoIdentidade(
        IdentidadePublica identidade, AssinadorInstancia assinador, KeyManager[] keyManagers) {
    public ContextoIdentidade {
        Objects.requireNonNull(identidade, "identidade");
        Objects.requireNonNull(assinador, "assinador");
        Objects.requireNonNull(keyManagers, "keyManagers");
        keyManagers = keyManagers.clone();
    }

    @Override
    public KeyManager[] keyManagers() {
        return keyManagers.clone();
    }
}
