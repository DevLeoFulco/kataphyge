package org.kataphyge.core.seguranca;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

public final class PermissoesArquivos {

    private PermissoesArquivos() { }

    public static Path prepararArquivo(Path arquivo) throws IOException {
        Path absoluto = arquivo.toAbsolutePath().normalize();
        if (Files.isSymbolicLink(absoluto)) {
            throw new IOException("Arquivo protegido não pode ser link simbólico");
        }
        Path diretorio = absoluto.getParent();
        if (diretorio == null) {
            throw new IOException("Arquivo protegido deve estar em um diretório");
        }
        Files.createDirectories(diretorio);
        proteger(diretorio, "rwx------");
        if (Files.exists(absoluto, LinkOption.NOFOLLOW_LINKS)) {
            proteger(absoluto, "rw-------");
        }
        return absoluto;
    }

    public static void protegerArquivo(Path arquivo) throws IOException {
        if (Files.exists(arquivo, LinkOption.NOFOLLOW_LINKS)) {
            proteger(arquivo, "rw-------");
        }
    }

    private static void proteger(Path caminho, String permissoes) throws IOException {
        try {
            Files.setPosixFilePermissions(caminho, PosixFilePermissions.fromString(permissoes));
        } catch (UnsupportedOperationException e) {
            // ACLs nativas do Windows protegem o diretório do perfil do usuário.
        }
    }
}
