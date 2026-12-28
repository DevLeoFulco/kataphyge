package org.kataphyge.core.api;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ServiceLoader;

/** Gerencia identidade pública; chaves privadas nunca atravessam esta API. */
public interface GerenciadorIdentidade {

    IdentidadePublica abrirOuCriar(
            Path arquivoKeystore, Papel papel, FonteSegredoKeystore fonteSegredo) throws IOException;

    IdentidadePublica consultarIdentidade(
            Path arquivoKeystore, FonteSegredoKeystore fonteSegredo) throws IOException;

    IdentidadePublica rotacionar(
            Path arquivoKeystore, Papel papel, FonteSegredoKeystore fonteSegredo) throws IOException;

    IdentidadePublica validarCertificado(byte[] certificadoDer) throws IOException;

    byte[] assinar(byte[] conteudo, Path arquivoKeystore, FonteSegredoKeystore fonteSegredo)
            throws IOException;

    static GerenciadorIdentidade carregar() {
        return ServiceLoader.load(GerenciadorIdentidade.class)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Gerenciador de identidade indisponível"));
    }
}
