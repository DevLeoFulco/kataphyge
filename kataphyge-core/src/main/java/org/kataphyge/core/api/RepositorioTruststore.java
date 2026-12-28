package org.kataphyge.core.api;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.ServiceLoader;
import java.util.UUID;

/** Truststore local: confiança somente após conferência humana do fingerprint. */
public interface RepositorioTruststore extends AutoCloseable {

    void inicializar(Path arquivoTruststore) throws IOException;

    List<PeerConfiavel> listarPeersConfiaveis() throws IOException;

    IdentidadePublica iniciarPareamento(byte[] certificadoDer, Papel papelEsperado) throws IOException;

    PeerConfiavel confirmarPareamento(
            byte[] certificadoDer,
            String host,
            int porta,
            Papel papelEsperado,
            String fingerprintConfirmado) throws IOException;

    boolean verificarCertificado(
            byte[] certificadoDer, UUID instanciaIdEsperada, Papel papelEsperado) throws IOException;

    void revogar(UUID instanciaId) throws IOException;

    @Override
    void close() throws IOException;

    static RepositorioTruststore abrir(Path arquivoTruststore) throws IOException {
        RepositorioTruststore repositorio = ServiceLoader.load(RepositorioTruststore.class)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Truststore de peers indisponível"));
        repositorio.inicializar(arquivoTruststore);
        return repositorio;
    }
}
