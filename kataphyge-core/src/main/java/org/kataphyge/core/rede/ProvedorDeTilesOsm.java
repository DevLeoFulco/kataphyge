package org.kataphyge.core.rede;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.util.Optional;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.concurrent.atomic.AtomicReferenceArray;
import org.kataphyge.core.api.ProvedorDeTilesPublicos;

/** Implementação interna: cache XYZ e cliente HTTPS controlado para os tiles do OpenStreetMap. */
public final class ProvedorDeTilesOsm implements ProvedorDeTilesPublicos {

    static final int MAX_TILE_BYTES = 4 * 1024 * 1024;
    private static final int MAGIC = 0x4b54504c;
    private static final int CABECALHO_BYTES = Integer.BYTES + Long.BYTES + Integer.BYTES;
    private static final int FAIXAS_LOCK = 64;

    private final Path diretorioCache;
    private final TransporteTiles transporte;
    private final Clock relogio;
    private final AtomicReferenceArray<Object> locks = new AtomicReferenceArray<>(FAIXAS_LOCK);

    public ProvedorDeTilesOsm() {
        this(Path.of(System.getProperty("user.home", "."), ".kataphyge", "cache", "tiles", "osm"),
                new ClienteHttpOsm(), Clock.systemUTC());
    }

    ProvedorDeTilesOsm(Path diretorioCache, TransporteTiles transporte, Clock relogio) {
        this.diretorioCache = diretorioCache.toAbsolutePath().normalize();
        this.transporte = transporte;
        this.relogio = relogio;
    }

    @Override
    public Optional<byte[]> obterTile(int zoom, int x, int y, boolean permitirRede) throws IOException {
        validarCoordenadas(zoom, x, y);
        Object lock = lockPara(zoom, x, y);
        synchronized (lock) {
            Path arquivo = arquivoTile(zoom, x, y);
            CacheTile cache = lerCache(arquivo);
            if (cache != null && (!permitirRede || cache.expiraEm() > relogio.millis())) {
                return Optional.of(cache.conteudo());
            }
            if (!permitirRede) {
                return Optional.empty();
            }

            RespostaTile resposta = transporte.obter(zoom, x, y);
            validarResposta(resposta);
            long expiraEm = expirarEm(resposta);
            byte[] conteudo = resposta.corpo().clone();
            if (expiraEm > relogio.millis()) {
                gravarCache(arquivo, new CacheTile(expiraEm, conteudo));
            }
            return Optional.of(conteudo);
        }
    }

    static void validarCoordenadas(int zoom, int x, int y) {
        if (zoom < 0 || zoom > 19) {
            throw new IllegalArgumentException("Zoom deve estar entre 0 e 19");
        }
        int limite = 1 << zoom;
        if (x < 0 || x >= limite || y < 0 || y >= limite) {
            throw new IllegalArgumentException("Coordenadas XYZ fora do zoom informado");
        }
    }

    private Object lockPara(int zoom, int x, int y) {
        int indice = Math.floorMod((zoom * 31 + x) * 31 + y, FAIXAS_LOCK);
        Object lock = locks.get(indice);
        if (lock != null) {
            return lock;
        }
        Object novo = new Object();
        if (locks.compareAndSet(indice, null, novo)) {
            return novo;
        }
        return locks.get(indice);
    }

    private Path arquivoTile(int zoom, int x, int y) {
        return diretorioCache.resolve(Integer.toString(zoom))
                .resolve(Integer.toString(x))
                .resolve(y + ".tile");
    }

    private CacheTile lerCache(Path arquivo) throws IOException {
        if (!Files.isRegularFile(arquivo, LinkOption.NOFOLLOW_LINKS)) {
            return null;
        }
        validarCaminhoCache(arquivo);
        long tamanho = Files.size(arquivo);
        if (tamanho < CABECALHO_BYTES || tamanho > CABECALHO_BYTES + MAX_TILE_BYTES) {
            Files.delete(arquivo);
            return null;
        }
        try (DataInputStream entrada = new DataInputStream(Files.newInputStream(arquivo))) {
            if (entrada.readInt() != MAGIC) {
                Files.delete(arquivo);
                return null;
            }
            long expiraEm = entrada.readLong();
            int tamanhoConteudo = entrada.readInt();
            if (tamanhoConteudo < 8 || tamanhoConteudo > MAX_TILE_BYTES
                    || tamanho != CABECALHO_BYTES + tamanhoConteudo) {
                Files.delete(arquivo);
                return null;
            }
            byte[] conteudo = entrada.readNBytes(tamanhoConteudo);
            if (conteudo.length != tamanhoConteudo || !pngValido(conteudo)) {
                Files.delete(arquivo);
                return null;
            }
            return new CacheTile(expiraEm, conteudo);
        }
    }

    private void gravarCache(Path arquivo, CacheTile cache) throws IOException {
        Path diretorio = arquivo.getParent();
        Files.createDirectories(diretorio);
        protegerDiretorio(diretorioCache);
        protegerDiretorio(diretorio);
        validarCaminhoCache(diretorio);
        Path temporario = Files.createTempFile(diretorio, ".tile-", ".tmp");
        try {
            try (DataOutputStream saida = new DataOutputStream(Files.newOutputStream(temporario))) {
                saida.writeInt(MAGIC);
                saida.writeLong(cache.expiraEm());
                saida.writeInt(cache.conteudo().length);
                saida.write(cache.conteudo());
            }
            try {
                Files.move(temporario, arquivo, StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporario, arquivo, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporario);
        }
    }

    private void validarCaminhoCache(Path caminho) throws IOException {
        Path raizReal = diretorioCache.toRealPath();
        Path caminhoReal = caminho.toRealPath();
        if (!caminhoReal.startsWith(raizReal)) {
            throw new IOException("Caminho de cache fora do diretório permitido");
        }
    }

    private static void protegerDiretorio(Path diretorio) throws IOException {
        try {
            Files.setPosixFilePermissions(diretorio, PosixFilePermissions.fromString("rwx------"));
        } catch (UnsupportedOperationException e) {
            // ACLs nativas do Windows protegem a pasta do perfil do usuário.
        }
    }

    private static void validarResposta(RespostaTile resposta) throws IOException {
        if (resposta.status() != 200) {
            throw new IOException("O provedor OSM respondeu HTTP " + resposta.status());
        }
        String mediaType = resposta.contentType() == null
                ? "" : resposta.contentType().split(";", 2)[0].trim();
        if (!"image/png".equalsIgnoreCase(mediaType) || !pngValido(resposta.corpo())) {
            throw new IOException("Resposta OSM não contém um PNG válido");
        }
        if (resposta.corpo().length > MAX_TILE_BYTES) {
            throw new IOException("Tile OSM excede o limite de tamanho");
        }
    }

    private long expirarEm(RespostaTile resposta) {
        long agora = relogio.millis();
        long duracao = ClienteHttpOsm.duracaoCacheMillis(resposta.cacheControl(), resposta.expires(), agora);
        if (duracao <= 0) {
            return agora;
        }
        try {
            return Math.addExact(agora, duracao);
        } catch (ArithmeticException e) {
            return Long.MAX_VALUE;
        }
    }

    private static boolean pngValido(byte[] bytes) {
        return bytes != null && bytes.length >= 8
                && (bytes[0] & 0xff) == 0x89
                && bytes[1] == 0x50
                && bytes[2] == 0x4e
                && bytes[3] == 0x47
                && bytes[4] == 0x0d
                && bytes[5] == 0x0a
                && bytes[6] == 0x1a
                && bytes[7] == 0x0a;
    }

    private record CacheTile(long expiraEm, byte[] conteudo) { }
}
