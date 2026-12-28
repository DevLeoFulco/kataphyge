package org.kataphyge.core.rede;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.security.Security;

final class ClienteHttpOsm implements TransporteTiles {

    static final String HOST = "tile.openstreetmap.org";
    static final String USER_AGENT = "Kataphyge/0.1 (desktop-cartografico)";
    private static final URI ENDPOINT = URI.create("https://" + HOST + "/");
    private static final Duration TIMEOUT = Duration.ofSeconds(8);
    private static final Duration TIMEOUT_SEMAFORO = Duration.ofSeconds(1);
    private static final long CACHE_PADRAO_MILLIS = Duration.ofHours(1).toMillis();
    private static final long CACHE_MAXIMO_MILLIS = Duration.ofDays(7).toMillis();
    private static final Semaphore CONCORRENCIA = new Semaphore(3);

    private final HttpClient cliente;
    private final ResolverDns resolvedor;

    ClienteHttpOsm() {
        this(construirCliente(), InetAddress::getAllByName);
    }

    ClienteHttpOsm(HttpClient cliente, ResolverDns resolvedor) {
        this.cliente = cliente;
        this.resolvedor = resolvedor;
    }

    @Override
    public RespostaTile obter(int zoom, int x, int y) throws IOException {
        ProvedorDeTilesOsm.validarCoordenadas(zoom, x, y);
        boolean adquirida;
        try {
            adquirida = CONCORRENCIA.tryAcquire(
                    TIMEOUT_SEMAFORO.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Busca de tile interrompida", e);
        }
        if (!adquirida) {
            throw new IOException("Limite de buscas simultâneas de tiles atingido");
        }
        CompletableFuture<HttpResponse<byte[]>> requisicao = null;
        try {
            validarDns(resolvedor, HOST);
            HttpRequest pedido = criarPedido(zoom, x, y);
            requisicao = cliente.sendAsync(pedido, resposta -> new CorpoLimitado());
            HttpResponse<byte[]> resposta =
                    requisicao.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            String contentType = resposta.headers().firstValue("Content-Type").orElse("");
            String cacheControl = resposta.headers().firstValue("Cache-Control").orElse("");
            String expires = resposta.headers().firstValue("Expires").orElse("");
            return new RespostaTile(resposta.statusCode(), contentType, cacheControl,
                    expires, resposta.body());
        } catch (java.util.concurrent.TimeoutException e) {
            if (requisicao != null) { requisicao.cancel(true); }
            throw new IOException("Tempo limite excedido ao buscar tile OSM", e);
        } catch (InterruptedException e) {
            if (requisicao != null) { requisicao.cancel(true); }
            Thread.currentThread().interrupt();
            throw new IOException("Busca de tile interrompida", e);
        } catch (java.util.concurrent.ExecutionException e) {
            Throwable causa = e.getCause();
            if (causa instanceof IOException io) { throw io; }
            throw new IOException("Falha na busca de tile OSM", causa);
        } finally {
            CONCORRENCIA.release();
        }
    }

    static HttpRequest criarPedido(int zoom, int x, int y) {
        ProvedorDeTilesOsm.validarCoordenadas(zoom, x, y);
        URI uri = ENDPOINT.resolve(zoom + "/" + x + "/" + y + ".png");
        if (!"https".equals(uri.getScheme()) || !HOST.equals(uri.getHost())) {
            throw new IllegalStateException("Destino OSM fora da allowlist");
        }
        return HttpRequest.newBuilder(uri)
                .timeout(TIMEOUT)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "image/png")
                .GET()
                .build();
    }

    static void validarDns(ResolverDns resolvedor, String host) throws IOException {
        if (!HOST.equals(host)) {
            throw new IOException("Host fora da allowlist de tiles");
        }
        InetAddress[] enderecos;
        try {
            enderecos = resolvedor.resolver(host);
        } catch (IOException | RuntimeException e) {
            throw new IOException("Falha ao resolver o host de tiles", e);
        }
        if (enderecos == null || enderecos.length == 0) {
            throw new IOException("O host de tiles não resolveu para endereços");
        }
        for (InetAddress endereco : enderecos) {
            if (endereco == null || !enderecoPublico(endereco)) {
                throw new IOException("O host de tiles resolveu para um endereço não público");
            }
        }
    }

    static boolean enderecoPublico(InetAddress endereco) {
        byte[] bytes = endereco.getAddress();
        if (endereco instanceof Inet6Address) {
            if (prefixo(bytes, new byte[] { 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, (byte) 0xff, (byte) 0xff }, 96)) {
                return ipv4Publico(new byte[] { bytes[12], bytes[13], bytes[14], bytes[15] });
            }
            if (prefixo(bytes, new byte[] { 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0 }, 96)
                    || prefixo(bytes, new byte[] { 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0 }, 128)
                    || prefixo(bytes, new byte[] { 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1 }, 128)
                    || prefixo(bytes, new byte[] { 0x00, 0x64, (byte) 0xff, (byte) 0x9b, 0, 1 }, 48)
                    || prefixo(bytes, new byte[] { 0x20, 0x02 }, 16)
                    || prefixo(bytes, new byte[] { 0x20, 0x01, 0, 0 }, 32)
                    || prefixo(bytes, new byte[] { 0x20, 0x01, 0x0d, (byte) 0xb8 }, 32)
                    || prefixo(bytes, new byte[] { 0x3f, (byte) 0xff }, 20)
                    || prefixo(bytes, new byte[] { 0x01, 0x00, 0, 0, 0, 0, 0, 0 }, 64)) {
                return false;
            }
            return prefixo(bytes, new byte[] { 0x20 }, 3)
                    && !prefixo(bytes, new byte[] { (byte) 0xfc }, 7)
                    && !prefixo(bytes, new byte[] { (byte) 0xfe, (byte) 0x80 }, 10)
                    && !prefixo(bytes, new byte[] { (byte) 0xff }, 8);
        }
        return ipv4Publico(bytes);
    }

    private static boolean ipv4Publico(byte[] bytes) {
        if (bytes.length != 4) { return false; }
        return !prefixo(bytes, new byte[] { 0 }, 8)
                && !prefixo(bytes, new byte[] { 10 }, 8)
                && !prefixo(bytes, new byte[] { 100, 64 }, 10)
                && !prefixo(bytes, new byte[] { 127 }, 8)
                && !prefixo(bytes, new byte[] { (byte) 169, (byte) 254 }, 16)
                && !prefixo(bytes, new byte[] { (byte) 172, 16 }, 12)
                && !prefixo(bytes, new byte[] { (byte) 192, 0, 0 }, 24)
                && !prefixo(bytes, new byte[] { (byte) 192, 0, 2 }, 24)
                && !prefixo(bytes, new byte[] { (byte) 192, (byte) 168 }, 16)
                && !prefixo(bytes, new byte[] { (byte) 192, (byte) 88, 99 }, 24)
                && !prefixo(bytes, new byte[] { (byte) 198, 18 }, 15)
                && !prefixo(bytes, new byte[] { (byte) 198, 51, 100 }, 24)
                && !prefixo(bytes, new byte[] { (byte) 203, 0, 113 }, 24)
                && !prefixo(bytes, new byte[] { (byte) 224 }, 4)
                && !prefixo(bytes, new byte[] { (byte) 240 }, 4);
    }

    private static boolean prefixo(byte[] endereco, byte[] prefixo, int bits) {
        if (prefixo.length > endereco.length) { return false; }
        int bytesCompletos = bits / 8;
        int bitsRestantes = bits % 8;
        for (int i = 0; i < bytesCompletos; i++) {
            if (endereco[i] != prefixo[i]) { return false; }
        }
        if (bitsRestantes == 0) { return true; }
        int mascara = 0xff << (8 - bitsRestantes);
        return (endereco[bytesCompletos] & mascara) == (prefixo[bytesCompletos] & mascara);
    }

    static long duracaoCacheMillis(String cacheControl, String expires, long agora) {
        String diretivas = cacheControl == null ? "" : cacheControl.toLowerCase(Locale.ROOT);
        if (diretivas.contains("no-store") || diretivas.contains("no-cache")) {
            return 0;
        }
        for (String diretiva : diretivas.split(",")) {
            String valor = diretiva.trim();
            if (valor.startsWith("max-age=")) {
                try {
                    long segundos = Long.parseLong(valor.substring("max-age=".length()).replace("\"", ""));
                    return Math.min(CACHE_MAXIMO_MILLIS, Math.max(0, Math.multiplyExact(segundos, 1000)));
                } catch (NumberFormatException | ArithmeticException e) {
                    return 0;
                }
            }
        }
        if (expires != null && !expires.isBlank()) {
            try {
                long instante = ZonedDateTime.parse(expires, DateTimeFormatter.RFC_1123_DATE_TIME)
                        .toInstant().toEpochMilli();
                return Math.min(CACHE_MAXIMO_MILLIS, Math.max(0, instante - agora));
            } catch (java.time.DateTimeException | ArithmeticException e) {
                return 0;
            }
        }
        return CACHE_PADRAO_MILLIS;
    }

    private static HttpClient construirCliente() {
        Security.setProperty("networkaddress.cache.ttl", "30");
        return HttpClient.newBuilder()
                .connectTimeout(TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER)
                .proxy(new ProxySelector() {
                    @Override
                    public List<Proxy> select(URI uri) {
                        return List.of(Proxy.NO_PROXY);
                    }

                    @Override
                    public void connectFailed(URI uri, SocketAddress endereco, IOException erro) {
                    }
                })
                .build();
    }

    private static final class CorpoLimitado implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> corpo = new CompletableFuture<>();
        private final ByteArrayOutputStream acumulado = new ByteArrayOutputStream();
        private Flow.Subscription assinatura;
        private int total;

        @Override
        public CompletionStage<byte[]> getBody() {
            return corpo;
        }

        @Override
        public void onSubscribe(Flow.Subscription assinatura) {
            this.assinatura = assinatura;
            assinatura.request(1);
        }

        @Override
        public void onNext(List<ByteBuffer> partes) {
            for (ByteBuffer parte : partes) {
                int tamanho = parte.remaining();
                if (tamanho > ProvedorDeTilesOsm.MAX_TILE_BYTES - total) {
                    assinatura.cancel();
                    corpo.completeExceptionally(new IOException("Tile OSM excede 4 MB"));
                    return;
                }
                byte[] bytes = new byte[tamanho];
                parte.get(bytes);
                acumulado.writeBytes(bytes);
                total += tamanho;
            }
            assinatura.request(1);
        }

        @Override
        public void onError(Throwable erro) {
            corpo.completeExceptionally(erro);
        }

        @Override
        public void onComplete() {
            corpo.complete(acumulado.toByteArray());
        }
    }
}
