package org.kataphyge.core.seguranca;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.Arrays;
import org.bouncycastle.crypto.PBEParametersGenerator;
import org.bouncycastle.crypto.digests.SHA256Digest;
import org.bouncycastle.crypto.generators.PKCS5S2ParametersGenerator;
import org.bouncycastle.crypto.params.KeyParameter;

final class SenhaKeystorePkcs12 implements AutoCloseable {

    static final int ITERACOES = 600_000;
    private static final int TAMANHO_SALT = 16;
    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    private final char[] senhaDerivada;

    private SenhaKeystorePkcs12(char[] senhaDerivada) {
        this.senhaDerivada = senhaDerivada;
    }

    static SenhaKeystorePkcs12 derivar(Path arquivoKeystore, char[] senhaOperador)
            throws IOException {
        Path saltFile = arquivoKeystore.resolveSibling(arquivoKeystore.getFileName() + ".salt");
        if (Files.isSymbolicLink(saltFile)) {
            throw new IOException("Salt do keystore não pode ser link simbólico");
        }
        byte[] salt = carregarOuCriarSalt(arquivoKeystore, saltFile);
        byte[] bytesSenha = null;
        byte[] bytesDerivados = null;
        try {
            bytesSenha = PBEParametersGenerator.PKCS5PasswordToUTF8Bytes(senhaOperador);
            PKCS5S2ParametersGenerator pbkdf2 =
                    new PKCS5S2ParametersGenerator(new SHA256Digest());
            pbkdf2.init(bytesSenha, salt, ITERACOES);
            bytesDerivados = ((KeyParameter) pbkdf2.generateDerivedParameters(512))
                    .getKey();
            return new SenhaKeystorePkcs12(hexadecimal(bytesDerivados));
        } catch (RuntimeException e) {
            throw new IOException("Falha na derivação PBKDF2 da senha do keystore", e);
        } finally {
            Arrays.fill(salt, (byte) 0);
            if (bytesSenha != null) { Arrays.fill(bytesSenha, (byte) 0); }
            if (bytesDerivados != null) { Arrays.fill(bytesDerivados, (byte) 0); }
        }
    }

    char[] senha() {
        return senhaDerivada;
    }

    @Override
    public void close() {
        Arrays.fill(senhaDerivada, '\0');
    }

    private static byte[] carregarOuCriarSalt(Path arquivoKeystore, Path saltFile) throws IOException {
        if (Files.exists(saltFile, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isRegularFile(saltFile, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                    || Files.size(saltFile) != TAMANHO_SALT) {
                throw new IOException("Salt persistido do keystore possui formato inválido");
            }
            PermissoesArquivos.protegerArquivo(saltFile);
            byte[] existente = Files.readAllBytes(saltFile);
            if (existente.length != TAMANHO_SALT) {
                Arrays.fill(existente, (byte) 0);
                throw new IOException("Salt persistido do keystore possui tamanho inválido");
            }
            return existente;
        }
        if (Files.exists(arquivoKeystore)) {
            throw new IOException("Salt do keystore ausente; identidade protegida não pode ser aberta");
        }
        byte[] novoSalt = new byte[TAMANHO_SALT];
        new SecureRandom().nextBytes(novoSalt);
        Path temporario = Files.createTempFile(saltFile.getParent(), ".kataphyge-salt-", ".tmp");
        try {
            PermissoesArquivos.protegerArquivo(temporario);
            Files.write(temporario, novoSalt);
            PermissoesArquivos.protegerArquivo(temporario);
            try {
                Files.move(temporario, saltFile, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporario, saltFile);
            }
            PermissoesArquivos.protegerArquivo(saltFile);
            return novoSalt.clone();
        } finally {
            Arrays.fill(novoSalt, (byte) 0);
            Files.deleteIfExists(temporario);
        }
    }

    private static char[] hexadecimal(byte[] bytes) {
        char[] resultado = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int valor = bytes[i] & 0xff;
            resultado[i * 2] = HEX[valor >>> 4];
            resultado[i * 2 + 1] = HEX[valor & 0x0f];
        }
        return resultado;
    }
}
