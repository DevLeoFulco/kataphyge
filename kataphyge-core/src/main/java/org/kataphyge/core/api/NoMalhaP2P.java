package org.kataphyge.core.api;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ServiceLoader;

/** Transporte HTTPS com autenticação mútua; não oferece modo sem TLS. */
public interface NoMalhaP2P extends AutoCloseable {

    void iniciar(
            ConfiguracaoMalha configuracao,
            Path arquivoKeystore,
            Papel papel,
            FonteSegredoKeystore fonteSegredo,
            RepositorioTruststore truststore,
            RepositorioEventosMalha eventos,
            ServicoAuditoria auditoria,
            OuvinteEventosMalha ouvinte) throws IOException;

    int portaEscuta();

    int portaPareamentoEscuta();

    IdentidadePublica obterCertificadoRemoto(String host, int porta) throws IOException;

    PeerConfiavel confirmarPareamento(
            String host, int porta, Papel papelEsperado, String fingerprintConfirmado) throws IOException;

    void publicar(EnvelopeEvento evento) throws IOException;

    RespostaReconciliacao reconciliar(PeerConfiavel peer) throws IOException;

    void assinarEventos(PeerConfiavel peer, OuvinteEventosMalha ouvinte) throws IOException;

    @Override
    void close() throws IOException;

    static NoMalhaP2P criar() {
        return ServiceLoader.load(NoMalhaP2P.class)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Nó P2P indisponível"));
    }
}
