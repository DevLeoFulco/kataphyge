package org.kataphyge.ui.mapa;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Fonte local, somente leitura, de arquivos XYZ no formato z/x/y.ext. */
public interface ProvedorDeTiles extends AutoCloseable {

    int LIMITE_TILE_BYTES = 16 * 1024 * 1024;

    byte[] ler(String caminho) throws IOException;

    String nome();

    @Override
    void close() throws IOException;

    static ProvedorDeTiles deDiretorio(Path diretorio) throws IOException {
        return new DiretorioDeTiles(diretorio);
    }

    static ProvedorDeTiles deZip(Path arquivo) throws IOException {
        return new ZipDeTiles(arquivo);
    }
}

final class DiretorioDeTiles implements ProvedorDeTiles {

    private final Path raiz;

    DiretorioDeTiles(Path diretorio) throws IOException {
        raiz = diretorio.toRealPath();
        if (!Files.isDirectory(raiz)) {
            throw new IOException("A fonte de tiles não é um diretório");
        }
    }

    @Override
    public byte[] ler(String caminho) throws IOException {
        Path arquivo = raiz.resolve(caminho).normalize();
        if (!arquivo.startsWith(raiz) || !Files.isRegularFile(arquivo)) {
            return null;
        }
        Path real = arquivo.toRealPath();
        if (!real.startsWith(raiz)) {
            return null;
        }
        try (InputStream entrada = Files.newInputStream(real)) {
            return lerLimitado(entrada);
        }
    }

    @Override
    public String nome() {
        return raiz.getFileName() == null ? raiz.toString() : raiz.getFileName().toString();
    }

    @Override
    public void close() {
    }

    private static byte[] lerLimitado(InputStream entrada) throws IOException {
        byte[] bytes = entrada.readNBytes(LIMITE_TILE_BYTES + 1);
        if (bytes.length > LIMITE_TILE_BYTES) {
            throw new IOException("Tile excede o limite de tamanho");
        }
        return bytes;
    }
}

final class ZipDeTiles implements ProvedorDeTiles {

    private final Path arquivo;
    private final ZipFile zip;

    ZipDeTiles(Path arquivo) throws IOException {
        Path real = arquivo.toRealPath();
        if (!Files.isRegularFile(real)
                || !real.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
            throw new IOException("A fonte de tiles deve ser um arquivo .zip");
        }
        this.arquivo = real;
        zip = new ZipFile(real.toFile());
    }

    @Override
    public synchronized byte[] ler(String caminho) throws IOException {
        ZipEntry entradaZip = zip.getEntry(caminho);
        if (entradaZip == null || entradaZip.isDirectory() || entradaZip.getSize() > LIMITE_TILE_BYTES) {
            return null;
        }
        try (InputStream entrada = zip.getInputStream(entradaZip)) {
            byte[] bytes = entrada.readNBytes(LIMITE_TILE_BYTES + 1);
            if (bytes.length > LIMITE_TILE_BYTES) {
                throw new IOException("Tile excede o limite de tamanho");
            }
            return bytes;
        }
    }

    @Override
    public String nome() {
        return arquivo.getFileName().toString();
    }

    @Override
    public synchronized void close() throws IOException {
        zip.close();
    }
}
