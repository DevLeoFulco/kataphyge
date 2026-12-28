package org.kataphyge.core.malha;

import java.io.IOException;
import java.net.Socket;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Map;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.X509ExtendedTrustManager;
import org.kataphyge.core.api.IdentidadePublica;
import org.kataphyge.core.api.PeerConfiavel;
import org.kataphyge.core.api.RepositorioTruststore;
import org.kataphyge.core.api.ServicoAuditoria;
import org.kataphyge.core.seguranca.GerenciadorIdentidadePkcs12;

final class TrustManagerMalha extends X509ExtendedTrustManager {

    private final GerenciadorIdentidadePkcs12 identidades;
    private final RepositorioTruststore truststore;
    private final PeerConfiavel esperado;
    private final boolean aceitarNovoPeer;
    private final ServicoAuditoria auditoria;

    TrustManagerMalha(
            GerenciadorIdentidadePkcs12 identidades,
            RepositorioTruststore truststore,
            PeerConfiavel esperado,
            boolean aceitarNovoPeer,
            ServicoAuditoria auditoria) {
        this.identidades = identidades;
        this.truststore = truststore;
        this.esperado = esperado;
        this.aceitarNovoPeer = aceitarNovoPeer;
        this.auditoria = auditoria;
    }

    @Override
    public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
        validar(chain);
    }

    @Override
    public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
        validar(chain);
    }

    @Override
    public void checkClientTrusted(X509Certificate[] chain, String authType, Socket socket)
            throws CertificateException {
        validar(chain);
    }

    @Override
    public void checkServerTrusted(X509Certificate[] chain, String authType, Socket socket)
            throws CertificateException {
        validar(chain);
    }

    @Override
    public void checkClientTrusted(X509Certificate[] chain, String authType, SSLEngine engine)
            throws CertificateException {
        validar(chain);
    }

    @Override
    public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine)
            throws CertificateException {
        validar(chain);
    }

    @Override
    public X509Certificate[] getAcceptedIssuers() {
        return new X509Certificate[0];
    }

    private void validar(X509Certificate[] chain) throws CertificateException {
        if (chain == null || chain.length != 1 || chain[0] == null) {
            throw new CertificateException("A malha aceita somente certificado X.509 autoassinado individual");
        }
        IdentidadePublica identidade;
        try {
            byte[] der = chain[0].getEncoded();
            identidade = identidades.validarCertificado(der);
            if (aceitarNovoPeer) {
                return;
            }
            if (esperado != null && (!identidade.instanciaId().equals(esperado.instanciaId())
                    || identidade.papel() != esperado.papelEsperado())) {
                negar(identidade, "IDENTIDADE_DIVERGENTE");
            }
            boolean confiavel = truststore.verificarCertificado(
                    der, identidade.instanciaId(), identidade.papel());
            if (!confiavel) {
                negar(identidade, "PEER_NAO_FIXADO_OU_REVOGADO");
            }
        } catch (IOException e) {
            throw new CertificateException("Certificado da malha inválido ou não confiável", e);
        }
    }

    private void negar(IdentidadePublica identidade, String motivo) throws CertificateException {
        try {
            auditoria.registrar("MALHA_AUTORIZACAO_NEGADA", Map.of(
                    "peerInstanciaId", NoMalhaP2PHttps.identificadorAuditoria(identidade.instanciaId()),
                    "papelCertificado", identidade.papel().name(),
                    "tipoEvento", "TLS_HANDSHAKE",
                    "motivo", motivo));
        } catch (IOException e) {
            throw new CertificateException("Peer rejeitado e auditoria da rejeição falhou", e);
        }
        throw new CertificateException("Peer desconhecido, divergente ou revogado");
    }
}
