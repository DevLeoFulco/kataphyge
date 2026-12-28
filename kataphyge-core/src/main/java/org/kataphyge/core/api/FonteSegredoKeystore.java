package org.kataphyge.core.api;

@FunctionalInterface
public interface FonteSegredoKeystore {
    /** Retorna um array mutável novo; o consumidor o sobrescreve assim que termina de usá-lo. */
    char[] obterSegredo();
}
