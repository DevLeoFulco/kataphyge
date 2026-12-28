package org.kataphyge.core.seguranca;

import java.util.Objects;
import org.kataphyge.core.api.IdentidadePublica;

public record ContextoIdentidade(IdentidadePublica identidade, AssinadorInstancia assinador) {
    public ContextoIdentidade {
        Objects.requireNonNull(identidade, "identidade");
        Objects.requireNonNull(assinador, "assinador");
    }
}
