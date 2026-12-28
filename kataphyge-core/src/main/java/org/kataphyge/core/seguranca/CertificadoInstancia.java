package org.kataphyge.core.seguranca;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.security.AlgorithmParameters;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Provider;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.ExtendedKeyUsage;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.asn1.x509.GeneralName;
import org.bouncycastle.asn1.x509.GeneralNames;
import org.bouncycastle.asn1.x509.KeyPurposeId;
import org.bouncycastle.asn1.x509.KeyUsage;
import org.bouncycastle.cert.X509CertificateHolder;
import org.bouncycastle.cert.X509v3CertificateBuilder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.operator.ContentSigner;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.kataphyge.core.api.IdentidadePublica;
import org.kataphyge.core.api.Papel;

public final class CertificadoInstancia {

    private static final String URN_INSTANCIA = "urn:kataphyge:instancia:";
    private static final String URN_PAPEL = "urn:kataphyge:papel:";
    private static final Provider BC = new BouncyCastleProvider();
    private static final SecureRandom ALEATORIO = new SecureRandom();

    private CertificadoInstancia() { }

    static Provider provider() {
        return BC;
    }

    public static boolean verificarAssinatura(byte[] conteudo, byte[] assinatura,
            java.security.PublicKey chavePublica) throws IOException {
        try {
            Signature verificador = Signature.getInstance("SHA256withECDSA", BC);
            verificador.initVerify(chavePublica);
            verificador.update(conteudo);
            return verificador.verify(assinatura);
        } catch (java.security.GeneralSecurityException e) {
            throw new IOException("Falha ao verificar assinatura ECDSA", e);
        }
    }

    static KeyPair gerarChaves() throws IOException {
        try {
            KeyPairGenerator gerador = KeyPairGenerator.getInstance("EC", BC);
            gerador.initialize(new ECGenParameterSpec("secp256r1"), ALEATORIO);
            return gerador.generateKeyPair();
        } catch (java.security.GeneralSecurityException e) {
            throw new IOException("Não foi possível gerar chaves ECDSA P-256", e);
        }
    }

    static X509Certificate gerarCertificado(UUID instanciaId, Papel papel, KeyPair chaves)
            throws IOException {
        try {
            Instant agora = Instant.now().truncatedTo(ChronoUnit.SECONDS);
            X500Name sujeito = new X500Name("CN=Kataphyge-" + instanciaId);
            X509v3CertificateBuilder construtor = new JcaX509v3CertificateBuilder(
                    sujeito,
                    new BigInteger(160, ALEATORIO).setBit(159),
                    java.util.Date.from(agora.minus(5, ChronoUnit.MINUTES)),
                    java.util.Date.from(agora.atZone(ZoneOffset.UTC).plusYears(5).toInstant()),
                    sujeito,
                    chaves.getPublic())
                    .addExtension(Extension.subjectAlternativeName, false, new GeneralNames(new GeneralName[] {
                        new GeneralName(GeneralName.uniformResourceIdentifier, URN_INSTANCIA + instanciaId),
                        new GeneralName(GeneralName.uniformResourceIdentifier, URN_PAPEL + papel.name())
                    }))
                    .addExtension(Extension.basicConstraints, true, new org.bouncycastle.asn1.x509.BasicConstraints(false))
                    .addExtension(Extension.keyUsage, true,
                            new KeyUsage(KeyUsage.digitalSignature))
                    .addExtension(Extension.extendedKeyUsage, false,
                            new ExtendedKeyUsage(new KeyPurposeId[] {
                                KeyPurposeId.id_kp_clientAuth, KeyPurposeId.id_kp_serverAuth
                            }));
            ContentSigner assinante = new JcaContentSignerBuilder("SHA256withECDSA")
                    .setProvider(BC)
                    .build(chaves.getPrivate());
            X509CertificateHolder titular = construtor.build(assinante);
            X509Certificate certificado = new JcaX509CertificateConverter()
                    .setProvider(BC)
                    .getCertificate(titular);
            certificado.verify(chaves.getPublic(), BC);
            return certificado;
        } catch (Exception e) {
            if (e instanceof IOException io) { throw io; }
            throw new IOException("Não foi possível criar o certificado X.509 da instância", e);
        }
    }

    static IdentidadePublica validar(byte[] der) throws IOException {
        return validar(der, true);
    }

    public static IdentidadePublica validarHistorico(byte[] der) throws IOException {
        return validar(der, false);
    }

    private static IdentidadePublica validar(byte[] der, boolean exigirValidadeAtual) throws IOException {
        if (der == null || der.length == 0 || der.length > 1_048_576) {
            throw new IOException("Certificado DER ausente ou acima do limite");
        }
        try {
            CertificateFactory fabrica = CertificateFactory.getInstance("X.509");
            Certificate certificadoLido = fabrica.generateCertificate(new ByteArrayInputStream(der));
            if (!(certificadoLido instanceof X509Certificate certificado)
                    || !MessageDigest.isEqual(certificado.getEncoded(), der)) {
                throw new IOException("Certificado DER inválido ou com bytes excedentes");
            }
            if (exigirValidadeAtual) {
                certificado.checkValidity();
            }
            if (!"SHA256withECDSA".equalsIgnoreCase(certificado.getSigAlgName())
                    || !(certificado.getPublicKey() instanceof ECPublicKey chave)
                    || !ehP256(chave.getParams())) {
                throw new IOException("Certificado não usa ECDSA P-256 com SHA-256");
            }
            certificado.verify(certificado.getPublicKey(), BC);

            UUID instanciaId = null;
            Papel papel = null;
            Collection<List<?>> sans = certificado.getSubjectAlternativeNames();
            if (sans != null) {
                for (List<?> san : sans) {
                    if (san.size() < 2 || !Integer.valueOf(GeneralName.uniformResourceIdentifier)
                            .equals(san.get(0)) || !(san.get(1) instanceof String urn)) {
                        continue;
                    }
                    if (urn.startsWith(URN_INSTANCIA)) {
                        if (instanciaId != null) {
                            throw new IOException("Certificado contém URNs de instância duplicadas");
                        }
                        instanciaId = UUID.fromString(urn.substring(URN_INSTANCIA.length()));
                    } else if (urn.startsWith(URN_PAPEL)) {
                        if (papel != null) {
                            throw new IOException("Certificado contém URNs de papel duplicadas");
                        }
                        papel = Papel.valueOf(urn.substring(URN_PAPEL.length()));
                    }
                }
            }
            if (instanciaId == null || papel == null) {
                throw new IOException("Certificado não contém as URNs de instância e papel exigidas");
            }
            byte[] certificadoDer = certificado.getEncoded();
            return new IdentidadePublica(instanciaId, papel, fingerprint(certificadoDer), certificadoDer);
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Certificado X.509 da instância inválido", e);
        }
    }

    static String fingerprint(byte[] certificadoDer) throws IOException {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(certificadoDer);
            List<String> grupos = new ArrayList<>(8);
            for (int i = 0; i < digest.length; i += 4) {
                grupos.add(HexFormat.of().withUpperCase().formatHex(digest, i, i + 4));
            }
            return String.join(" ", grupos);
        } catch (java.security.GeneralSecurityException e) {
            throw new IOException("SHA-256 indisponível para fingerprint", e);
        }
    }

    private static boolean ehP256(ECParameterSpec parametros) throws Exception {
        AlgorithmParameters ec = AlgorithmParameters.getInstance("EC", BC);
        ec.init(new ECGenParameterSpec("secp256r1"));
        ECParameterSpec esperado = ec.getParameterSpec(ECParameterSpec.class);
        return parametros.getCurve().equals(esperado.getCurve())
                && parametros.getGenerator().equals(esperado.getGenerator())
                && parametros.getOrder().equals(esperado.getOrder())
                && parametros.getCofactor() == esperado.getCofactor();
    }
}
