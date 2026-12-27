package org.kataphyge.ui.mapa;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.kataphyge.core.api.ProvedorDeTilesPublicos;

/**
 * Servidor HTTP local que entrega os arquivos estáticos do mapa ao WebView (ADR 0002, Decisão 4).
 *
 * <ul>
 *   <li>Escuta somente em 127.0.0.1, porta efêmera. Nunca em 0.0.0.0.</li>
 *   <li>Somente GET, arquivos estáticos conhecidos e tiles de uma fonte local validada.</li>
 *   <li>Toda resposta leva Content-Security-Policy restritiva.</li>
 *   <li>Dados de negócio não passam por aqui; vão pela ponte Java/JS do WebEngine.</li>
 * </ul>
 */
public final class ServidorLocalDoMapa implements AutoCloseable {

    /**
     * Zero saída para a internet: tudo só da própria origem (127.0.0.1:porta).
     * O data: em img-src é a exceção pontual para o ícone e os testes PNG inline; não permite rede.
     */
    public static final String CSP = String.join("; ",
            "default-src 'none'",
            "script-src 'self'",
            "style-src 'self'",
            "img-src 'self' data:",
            "font-src 'self'",
            "connect-src 'self'",
            "base-uri 'none'",
            "form-action 'none'",
            "frame-ancestors 'none'");

    /** Somente arquivos planos: nada de subpastas, "..", "%" ou "\". */
    private static final Pattern CAMINHO_PERMITIDO = Pattern.compile("/[A-Za-z0-9._-]+");
    private static final Pattern TILE_PERMITIDO =
            Pattern.compile("/tiles/(\\d+)/(\\d+)/(\\d+)\\.(png|webp)");
    private static final int ZOOM_MAXIMO = 22;

    private static final Map<String, String> TIPOS = Map.of(
            "html", "text/html; charset=utf-8",
            "js", "text/javascript; charset=utf-8",
            "css", "text/css; charset=utf-8",
            "json", "application/json; charset=utf-8",
            "geojson", "application/geo+json; charset=utf-8");

    private final String pastaDeRecursos;
    private final Object travaProvedorDeTiles = new Object();
    private HttpServer servidor;
    private ExecutorService executor;
    private ProvedorDeTiles provedorDeTiles;
    private volatile ProvedorDeTilesPublicos provedorDeTilesPublicos;
    private volatile boolean modoOnlineHabilitado;

    public ServidorLocalDoMapa() {
        this("/mapa");
    }

    ServidorLocalDoMapa(String pastaDeRecursos) {
        this.pastaDeRecursos = pastaDeRecursos;
    }

    public synchronized void iniciar() throws IOException {
        if (servidor != null) {
            throw new IllegalStateException("Servidor já iniciado");
        }
        InetAddress loopback = InetAddress.getLoopbackAddress();
        if (!(loopback instanceof Inet4Address)) {
            // Falha fechada: o POC exige 127.0.0.1.
            throw new IllegalStateException("Loopback IPv4 (127.0.0.1) indisponível: " + loopback);
        }
        HttpServer novo = HttpServer.create(new InetSocketAddress(loopback, 0), 0);
        ExecutorService novoExecutor = Executors.newVirtualThreadPerTaskExecutor();
        novo.setExecutor(novoExecutor);
        novo.createContext("/", this::tratar);
        novo.start();
        this.servidor = novo;
        this.executor = novoExecutor;
    }

    /** Endereço real de escuta (usado também pelos testes para provar o bind em loopback). */
    public synchronized InetSocketAddress enderecoDeEscuta() {
        exigirIniciado();
        return servidor.getAddress();
    }

    public synchronized String urlBase() {
        return "http://127.0.0.1:" + enderecoDeEscuta().getPort() + "/";
    }

    /** Substitui ou remove a fonte de tiles; nunca extrai arquivos de ZIP para o disco. */
    public void configurarProvedorDeTiles(ProvedorDeTiles novo) throws IOException {
        synchronized (travaProvedorDeTiles) {
            if (provedorDeTiles != null && provedorDeTiles != novo) {
                provedorDeTiles.close();
            }
            provedorDeTiles = novo;
        }
    }

    public void configurarProvedorDeTilesPublicos(ProvedorDeTilesPublicos novo) {
        provedorDeTilesPublicos = novo;
    }

    public void definirModoOnlineHabilitado(boolean habilitado) {
        modoOnlineHabilitado = habilitado;
    }

    public boolean modoOnlineHabilitado() {
        return modoOnlineHabilitado;
    }

    @Override
    public synchronized void close() {
        if (servidor != null) {
            servidor.stop(0);
            executor.shutdownNow();
            servidor = null;
            executor = null;
        }
        synchronized (travaProvedorDeTiles) {
            if (provedorDeTiles != null) {
                try {
                    provedorDeTiles.close();
                } catch (IOException e) {
                    throw new IllegalStateException("Falha ao fechar a fonte local de tiles", e);
                } finally {
                    provedorDeTiles = null;
                }
            }
        }
    }

    private void exigirIniciado() {
        if (servidor == null) {
            throw new IllegalStateException("Servidor não iniciado");
        }
    }

    private void tratar(HttpExchange troca) throws IOException {
        try (troca) {
            aplicarCabecalhosDeSeguranca(troca.getResponseHeaders());

            if (!hostPermitido(troca)) {
                semCorpo(troca, 400);
                return;
            }
            if (!"GET".equals(troca.getRequestMethod())) {
                troca.getResponseHeaders().set("Allow", "GET");
                semCorpo(troca, 405);
                return;
            }

            String caminho = troca.getRequestURI().getRawPath();
            if (caminho != null && caminho.startsWith("/tiles/")) {
                servirTile(troca, caminho);
                return;
            }
            if ("/".equals(caminho)) {
                caminho = "/index.html";
            }
            if (caminho == null || !CAMINHO_PERMITIDO.matcher(caminho).matches()) {
                semCorpo(troca, 404);
                return;
            }
            String tipo = tipoPorExtensao(caminho);
            if (tipo == null) {
                semCorpo(troca, 404);
                return;
            }

            try (InputStream arquivo = ServidorLocalDoMapa.class
                    .getResourceAsStream(pastaDeRecursos + caminho)) {
                if (arquivo == null) {
                    if ("/urbano.geojson".equals(caminho)) {
                        byte[] vazio = "{\"type\":\"FeatureCollection\",\"features\":[]}"
                                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                        troca.getResponseHeaders().set("Content-Type", tipo);
                        troca.sendResponseHeaders(200, vazio.length);
                        try (OutputStream saida = troca.getResponseBody()) {
                            saida.write(vazio);
                        }
                        return;
                    }
                    semCorpo(troca, 404);
                    return;
                }
                byte[] corpo = arquivo.readAllBytes();
                troca.getResponseHeaders().set("Content-Type", tipo);
                troca.sendResponseHeaders(200, corpo.length == 0 ? -1 : corpo.length);
                if (corpo.length > 0) {
                    try (OutputStream saida = troca.getResponseBody()) {
                        saida.write(corpo);
                    }
                }
            }
        }
    }

    private void servirTile(HttpExchange troca, String caminho) throws IOException {
        Matcher matcher = TILE_PERMITIDO.matcher(caminho);
        if (!matcher.matches()) {
            semCorpo(troca, 404);
            return;
        }
        int zoom;
        try {
            zoom = Integer.parseInt(matcher.group(1));
            Integer.parseInt(matcher.group(2));
            Integer.parseInt(matcher.group(3));
        } catch (NumberFormatException e) {
            semCorpo(troca, 404);
            return;
        }
        if (zoom > ZOOM_MAXIMO) {
            semCorpo(troca, 404);
            return;
        }

        byte[] conteudo;
        synchronized (travaProvedorDeTiles) {
            conteudo = provedorDeTiles == null ? null : provedorDeTiles.ler(caminho.substring(7));
        }
        if (conteudo != null) {
            responderTile(troca, conteudo, "png".equals(matcher.group(4)) ? "image/png" : "image/webp");
            return;
        }
        if (!"png".equals(matcher.group(4)) || provedorDeTilesPublicos == null) {
            semCorpo(troca, 404);
            return;
        }
        try {
            var tile = provedorDeTilesPublicos.obterTile(
                    zoom, Integer.parseInt(matcher.group(2)), Integer.parseInt(matcher.group(3)),
                    modoOnlineHabilitado);
            if (tile.isEmpty()) {
                semCorpo(troca, 404);
                return;
            }
            responderTile(troca, tile.orElseThrow(), "image/png");
        } catch (IllegalArgumentException e) {
            semCorpo(troca, 404);
        } catch (IOException e) {
            semCorpo(troca, 502);
        }
    }

    private static void responderTile(HttpExchange troca, byte[] conteudo, String tipo) throws IOException {
        troca.getResponseHeaders().set("Content-Type", tipo);
        troca.sendResponseHeaders(200, conteudo.length == 0 ? -1 : conteudo.length);
        if (conteudo.length > 0) {
            try (OutputStream saida = troca.getResponseBody()) {
                saida.write(conteudo);
            }
        }
    }

    /** Defesa contra DNS rebinding: só aceita Host igual ao endereço real do servidor. */
    private boolean hostPermitido(HttpExchange troca) {
        String host = troca.getRequestHeaders().getFirst("Host");
        return ("127.0.0.1:" + servidor.getAddress().getPort()).equals(host);
    }

    private static void aplicarCabecalhosDeSeguranca(Headers cabecalhos) {
        cabecalhos.set("Content-Security-Policy", CSP);
        cabecalhos.set("X-Content-Type-Options", "nosniff");
        cabecalhos.set("Referrer-Policy", "no-referrer");
        cabecalhos.set("Cache-Control", "no-store");
    }

    private static void semCorpo(HttpExchange troca, int status) throws IOException {
        troca.sendResponseHeaders(status, -1);
    }

    private static String tipoPorExtensao(String caminho) {
        int ponto = caminho.lastIndexOf('.');
        if (ponto < 0) {
            return null;
        }
        return TIPOS.get(caminho.substring(ponto + 1).toLowerCase(java.util.Locale.ROOT));
    }
}
