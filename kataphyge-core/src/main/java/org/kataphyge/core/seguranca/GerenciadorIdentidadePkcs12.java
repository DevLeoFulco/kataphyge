package org.kataphyge.core.seguranca;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.Key;
import java.security.KeyPair;
import java.security.KeyStore;
import javax.net.ssl.KeyManagerFactory;
import java.security.Signature;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.UUID;
import org.kataphyge.core.api.FonteSegredoKeystore;
import org.kataphyge.core.api.GerenciadorIdentidade;
import org.kataphyge.core.api.IdentidadePublica;
import org.kataphyge.core.api.Papel;

public final class GerenciadorIdentidadePkcs12 implements GerenciadorIdentidade {

    static final String ALIAS = "kataphyge-identidade";
    private static final int SENHA_MINIMA = 12;

    @Override
    public synchronized IdentidadePublica abrirOuCriar(
            Path arquivoKeystore, Papel papel, FonteSegredoKeystore fonteSegredo) throws IOException {
        if (papel == null) { throw new IllegalArgumentException("Papel obrigatório"); }
        char[] segredo = obterSegredo(fonteSegredo);
        try {
            validarSegredo(segredo);
            Path arquivo = PermissoesArquivos.prepararArquivo(arquivoKeystore);
            try (SenhaKeystorePkcs12 senha = SenhaKeystorePkcs12.derivar(arquivo, segredo)) {
                if (Files.exists(arquivo)) {
                    IdentidadePublica identidade = abrir(arquivo, senha.senha());
                    exigirPapel(identidade, papel);
                    return identidade;
                }
                return gerarEGravar(arquivo, UUID.randomUUID(), papel, senha.senha());
            }
        } finally {
            Arrays.fill(segredo, '\0');
        }
    }

    @Override
    public IdentidadePublica consultarIdentidade(Path arquivoKeystore, FonteSegredoKeystore fonteSegredo)
            throws IOException {
        char[] segredo = obterSegredo(fonteSegredo);
        try {
            validarSegredo(segredo);
            Path arquivo = PermissoesArquivos.prepararArquivo(arquivoKeystore);
            try (SenhaKeystorePkcs12 senha = SenhaKeystorePkcs12.derivar(arquivo, segredo)) {
                return abrir(arquivo, senha.senha());
            }
        } finally {
            Arrays.fill(segredo, '\0');
        }
    }

    @Override
    public synchronized IdentidadePublica rotacionar(
            Path arquivoKeystore, Papel papel, FonteSegredoKeystore fonteSegredo) throws IOException {
        if (papel == null) { throw new IllegalArgumentException("Papel obrigatório"); }
        char[] segredo = obterSegredo(fonteSegredo);
        try {
            validarSegredo(segredo);
            Path arquivo = PermissoesArquivos.prepararArquivo(arquivoKeystore);
            try (SenhaKeystorePkcs12 senha = SenhaKeystorePkcs12.derivar(arquivo, segredo)) {
                UUID instanciaId = Files.exists(arquivo)
                        ? abrir(arquivo, senha.senha()).instanciaId() : UUID.randomUUID();
                return gerarEGravar(arquivo, instanciaId, papel, senha.senha());
            }
        } finally {
            Arrays.fill(segredo, '\0');
        }
    }

    @Override
    public IdentidadePublica validarCertificado(byte[] certificadoDer) throws IOException {
        return CertificadoInstancia.validar(certificadoDer.clone());
    }

    @Override
    public byte[] assinar(byte[] conteudo, Path arquivoKeystore, FonteSegredoKeystore fonteSegredo)
            throws IOException {
        if (conteudo == null) { throw new IllegalArgumentException("Conteúdo obrigatório"); }
        char[] segredo = obterSegredo(fonteSegredo);
        try {
            validarSegredo(segredo);
            Path arquivo = PermissoesArquivos.prepararArquivo(arquivoKeystore);
            try (SenhaKeystorePkcs12 senha = SenhaKeystorePkcs12.derivar(arquivo, segredo)) {
                KeyStore keystore = carregar(arquivo, senha.senha());
                return criarAssinador(chavePrivada(keystore, senha.senha())).assinar(conteudo);
            }
        } finally {
            Arrays.fill(segredo, '\0');
        }
    }

    public synchronized ContextoIdentidade abrirContexto(
            Path arquivoKeystore, Papel papel, FonteSegredoKeystore fonteSegredo) throws IOException {
        if (papel == null) { throw new IllegalArgumentException("Papel obrigatório"); }
        char[] segredo = obterSegredo(fonteSegredo);
        try {
            validarSegredo(segredo);
            Path arquivo = PermissoesArquivos.prepararArquivo(arquivoKeystore);
            try (SenhaKeystorePkcs12 senha = SenhaKeystorePkcs12.derivar(arquivo, segredo)) {
                KeyStore keystore;
                X509Certificate certificado;
                java.security.PrivateKey chavePrivada;
                if (Files.exists(arquivo)) {
                    keystore = carregar(arquivo, senha.senha());
                    certificado = certificado(keystore);
                    IdentidadePublica existente = CertificadoInstancia.validar(certificado.getEncoded());
                    exigirPapel(existente, papel);
                    chavePrivada = chavePrivada(keystore, senha.senha());
                } else {
                    KeyPair chaves = CertificadoInstancia.gerarChaves();
                    certificado = CertificadoInstancia.gerarCertificado(UUID.randomUUID(), papel, chaves);
                    keystore = novoKeystore();
                    try {
                        keystore.load(null, senha.senha());
                        keystore.setKeyEntry(ALIAS, chaves.getPrivate(), senha.senha(),
                                new java.security.cert.Certificate[] { certificado });
                    } catch (Exception e) {
                        throw new IOException("Não foi possível inicializar o keystore PKCS#12", e);
                    }
                    gravarKeystore(arquivo, keystore, senha.senha());
                    chavePrivada = chaves.getPrivate();
                }
                IdentidadePublica identidade = CertificadoInstancia.validar(certificado.getEncoded());
                return new ContextoIdentidade(identidade, criarAssinador(chavePrivada),
                        criarKeyManagers(keystore, senha.senha()));
            }
        } catch (java.security.cert.CertificateEncodingException e) {
            throw new IOException("Não foi possível ler o certificado da identidade", e);
        } finally {
            Arrays.fill(segredo, '\0');
        }
    }

    private static AssinadorInstancia criarAssinador(java.security.PrivateKey chavePrivada) {
        return conteudo -> {
            if (conteudo == null) { throw new IllegalArgumentException("Conteúdo obrigatório"); }
            try {
                Signature assinante = Signature.getInstance("SHA256withECDSA", CertificadoInstancia.provider());
                assinante.initSign(chavePrivada);
                assinante.update(conteudo.clone());
                return assinante.sign();
            } catch (java.security.GeneralSecurityException e) {
                throw new IOException("Falha ao assinar com a identidade da instância", e);
            }
        };
    }

    private static javax.net.ssl.KeyManager[] criarKeyManagers(KeyStore keystore, char[] senha)
            throws IOException {
        try {
            KeyManagerFactory fabrica = KeyManagerFactory.getInstance(
                    KeyManagerFactory.getDefaultAlgorithm());
            fabrica.init(keystore, senha);
            return fabrica.getKeyManagers();
        } catch (java.security.GeneralSecurityException e) {
            throw new IOException("Não foi possível inicializar as chaves TLS da instância", e);
        }
    }

    private IdentidadePublica gerarEGravar(Path arquivo, UUID instanciaId, Papel papel, char[] segredo)
            throws IOException {
        KeyPair chaves = CertificadoInstancia.gerarChaves();
        X509Certificate certificado = CertificadoInstancia.gerarCertificado(instanciaId, papel, chaves);
        Path temporario = Files.createTempFile(arquivo.getParent(), ".kataphyge-", ".p12.tmp");
        try {
            protegerArquivo(temporario);
            KeyStore keystore = novoKeystore();
            try {
                keystore.load(null, segredo);
                keystore.setKeyEntry(ALIAS, chaves.getPrivate(), segredo, new java.security.cert.Certificate[] {
                    certificado
                });
                try (OutputStream saida = Files.newOutputStream(temporario)) {
                    keystore.store(saida, segredo);
                }
            } catch (Exception e) {
                throw new IOException("Não foi possível proteger a identidade em PKCS#12", e);
            }
            protegerArquivo(temporario);
            try {
                Files.move(temporario, arquivo, StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporario, arquivo, StandardCopyOption.REPLACE_EXISTING);
            }
            protegerArquivo(arquivo);
            return CertificadoInstancia.validar(certificado.getEncoded());
        } catch (java.security.cert.CertificateEncodingException e) {
            throw new IOException("Não foi possível codificar o certificado da instância", e);
        } finally {
            Files.deleteIfExists(temporario);
        }
    }

    private static IdentidadePublica abrir(Path arquivo, char[] segredo) throws IOException {
        KeyStore keystore = carregar(arquivo, segredo);
        try {
            return CertificadoInstancia.validar(certificado(keystore).getEncoded());
        } catch (java.security.cert.CertificateEncodingException e) {
            throw new IOException("Não foi possível ler o certificado do keystore", e);
        }
    }

    private static X509Certificate certificado(KeyStore keystore) throws IOException {
        try {
            java.security.cert.Certificate certificado = keystore.getCertificate(ALIAS);
            if (!(certificado instanceof X509Certificate x509)) {
                throw new IOException("Keystore não contém certificado X.509 da instância");
            }
            return x509;
        } catch (java.security.KeyStoreException e) {
            throw new IOException("Não foi possível ler o certificado do keystore", e);
        }
    }

    private static java.security.PrivateKey chavePrivada(KeyStore keystore, char[] segredo)
            throws IOException {
        try {
            Key chave = keystore.getKey(ALIAS, segredo);
            if (!(chave instanceof java.security.PrivateKey chavePrivada)) {
                throw new IOException("Keystore não contém uma chave privada de instância");
            }
            return chavePrivada;
        } catch (java.security.GeneralSecurityException e) {
            throw new IOException("Não foi possível acessar a chave privada do keystore", e);
        }
    }

    private static void gravarKeystore(Path arquivo, KeyStore keystore, char[] segredo) throws IOException {
        Path temporario = Files.createTempFile(arquivo.getParent(), ".kataphyge-", ".p12.tmp");
        try {
            protegerArquivo(temporario);
            try (OutputStream saida = Files.newOutputStream(temporario)) {
                keystore.store(saida, segredo);
            } catch (Exception e) {
                throw new IOException("Não foi possível gravar keystore PKCS#12", e);
            }
            protegerArquivo(temporario);
            try {
                Files.move(temporario, arquivo, StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporario, arquivo, StandardCopyOption.REPLACE_EXISTING);
            }
            protegerArquivo(arquivo);
        } finally {
            Files.deleteIfExists(temporario);
        }
    }

    private static KeyStore carregar(Path arquivo, char[] segredo) throws IOException {
        if (!Files.isRegularFile(arquivo)) {
            throw new IOException("Keystore PKCS#12 não encontrado");
        }
        KeyStore keystore = novoKeystore();
        try (InputStream entrada = Files.newInputStream(arquivo)) {
            keystore.load(entrada, segredo);
            return keystore;
        } catch (IOException e) {
            throw new IOException("Senha incorreta ou keystore PKCS#12 inválido", e);
        } catch (Exception e) {
            throw new IOException("Não foi possível abrir o keystore PKCS#12", e);
        }
    }

    private static KeyStore novoKeystore() throws IOException {
        try {
            return KeyStore.getInstance("PKCS12");
        } catch (java.security.GeneralSecurityException e) {
            throw new IOException("Provedor PKCS#12 indisponível", e);
        }
    }

    private static char[] obterSegredo(FonteSegredoKeystore fonte) throws IOException {
        if (fonte == null) { throw new IllegalArgumentException("Fonte de segredo obrigatória"); }
        char[] segredo = fonte.obterSegredo();
        if (segredo == null) { throw new IOException("A fonte não forneceu a senha do keystore"); }
        return segredo;
    }

    private static void validarSegredo(char[] segredo) throws IOException {
        if (segredo.length < SENHA_MINIMA) {
            throw new IOException("A senha do keystore deve conter pelo menos 12 caracteres");
        }
        boolean naoBranco = false;
        for (char caractere : segredo) {
            naoBranco |= !Character.isWhitespace(caractere);
        }
        if (!naoBranco) {
            throw new IOException("A senha do keystore não pode ser vazia ou composta por espaços");
        }
    }

    private static void exigirPapel(IdentidadePublica identidade, Papel esperado) throws IOException {
        if (identidade.papel() != esperado) {
            throw new IOException("O papel do certificado não corresponde ao papel configurado");
        }
    }

    private static void protegerArquivo(Path arquivo) throws IOException {
        PermissoesArquivos.protegerArquivo(arquivo);
    }
}
