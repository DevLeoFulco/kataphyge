package org.kataphyge.core.seguranca;

import java.io.IOException;

@FunctionalInterface
public interface AssinadorInstancia {
    byte[] assinar(byte[] conteudo) throws IOException;
}
