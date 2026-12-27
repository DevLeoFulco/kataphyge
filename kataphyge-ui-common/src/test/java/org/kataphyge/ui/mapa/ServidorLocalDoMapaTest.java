package org.kataphyge.ui.mapa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.kataphyge.core.api.ProvedorDeTilesPublicos;

class ServidorLocalDoMapaTest {

    private ServidorLocalDoMapa servidor;
    @TempDir
    private Path pastaTemporaria;

    @BeforeEach
    void iniciar() throws IOException {
        servidor = new ServidorLocalDoMapa();
        servidor.iniciar();
    }

    @AfterEach
    void parar() {
        servidor.close();
    }

    @Test
    void escutaSomenteEmLoopbackIPv4ComPortaEfemera() {
        InetSocketAddress endereco = servidor.enderecoDeEscuta();
        assertTrue(endereco.getAddress().isLoopbackAddress());
        assertEquals("127.0.0.1", endereco.getAddress().getHostAddress());
        assertTrue(endereco.getPort() > 0);
    }

    @Test
    void entregaIndexComCabecalhosDeSeguranca() throws IOException {
        Resposta r = requisitar("GET", "/", null);
        assertEquals(200, r.status());
        assertEquals(ServidorLocalDoMapa.CSP, r.cabecalho("content-security-policy"));
        assertEquals("nosniff", r.cabecalho("x-content-type-options"));
        assertEquals("no-store", r.cabecalho("cache-control"));
        assertTrue(r.cabecalho("content-type").startsWith("text/html"));
    }

    @Test
    void entregaMapaMundiGeoJsonLocal() throws IOException {
        Resposta resposta = requisitar("GET", "/mundo.geojson", null);
        assertEquals(200, resposta.status());
        assertEquals("application/geo+json; charset=utf-8", resposta.cabecalho("content-type"));
        assertTrue(new String(resposta.corpo(), StandardCharsets.UTF_8).contains("\"FeatureCollection\""));
        assertTrue(resposta.corpo().length > 500_000);
    }

    @Test
    void camadaUrbanaAusenteEGeoJsonVazioSemGerarErro() throws IOException {
        Resposta resposta = requisitar("GET", "/urbano.geojson", null);
        assertEquals(200, resposta.status());
        assertEquals("application/geo+json; charset=utf-8", resposta.cabecalho("content-type"));
        assertEquals("{\"type\":\"FeatureCollection\",\"features\":[]}",
                new String(resposta.corpo(), StandardCharsets.UTF_8));
    }

    @Test
    void cspNaoLiberaOrigensExternasNemInline() {
        String csp = ServidorLocalDoMapa.CSP;
        assertFalse(csp.contains("*"));
        assertFalse(csp.contains("http:"));
        assertFalse(csp.contains("https:"));
        assertFalse(csp.contains("unsafe-"));
        assertTrue(csp.contains("default-src 'none'"));
        assertTrue(csp.contains("connect-src 'self'"));
        assertTrue(csp.contains("script-src 'self'"));
        assertTrue(csp.contains("img-src 'self' data:"));
    }

    @Test
    void rejeitaMetodosDiferentesDeGet() throws IOException {
        for (String metodo : List.of("POST", "PUT", "DELETE", "HEAD", "OPTIONS")) {
            Resposta r = requisitar(metodo, "/", null);
            assertEquals(405, r.status(), metodo);
            assertEquals("GET", r.cabecalho("allow"), metodo);
        }
    }

    @Test
    void rejeitaCaminhosForaDaListaPermitida() throws IOException {
        List<String> maus = List.of(
                "/..%2f..%2fpom.xml",
                "/%2e%2e/x",
                "/a/b.js",
                "/index.html%00",
                "/segredo.exe",
                "/..",
                "/.html",
                "/nao-existe.js");
        for (String caminho : maus) {
            assertEquals(404, requisitar("GET", caminho, null).status(), caminho);
        }
    }

    @Test
    void rejeitaHostDiferenteDoServidor() throws IOException {
        assertEquals(400, requisitar("GET", "/", "evil.example").status());
        assertEquals(400, requisitar("GET", "/", "127.0.0.1:1").status());
    }

    @Test
    void serveTileDeDiretorioLocal() throws IOException {
        byte[] bytes = { 1, 2, 3, 4 };
        Path tiles = Files.createDirectories(pastaTemporaria.resolve("3/4"));
        Files.write(tiles.resolve("5.png"), bytes);
        servidor.configurarProvedorDeTiles(ProvedorDeTiles.deDiretorio(pastaTemporaria));

        Resposta resposta = requisitar("GET", "/tiles/3/4/5.png", null);
        assertEquals(200, resposta.status());
        assertEquals("image/png", resposta.cabecalho("content-type"));
        assertEquals(ServidorLocalDoMapa.CSP, resposta.cabecalho("content-security-policy"));
        org.junit.jupiter.api.Assertions.assertArrayEquals(bytes, resposta.corpo());
    }

    @Test
    void serveTileDeArquivoZipLocal() throws IOException {
        byte[] bytes = { 9, 8, 7 };
        Path zip = pastaTemporaria.resolve("pacote.zip");
        try (ZipOutputStream saida = new ZipOutputStream(Files.newOutputStream(zip))) {
            saida.putNextEntry(new ZipEntry("5/10/11.webp"));
            saida.write(bytes);
            saida.closeEntry();
        }
        servidor.configurarProvedorDeTiles(ProvedorDeTiles.deZip(zip));

        Resposta resposta = requisitar("GET", "/tiles/5/10/11.webp", null);
        assertEquals(200, resposta.status());
        assertEquals("image/webp", resposta.cabecalho("content-type"));
        org.junit.jupiter.api.Assertions.assertArrayEquals(bytes, resposta.corpo());
    }

    @Test
    void tilesAusentesOuSemPacoteRetornam404() throws IOException {
        assertEquals(404, requisitar("GET", "/tiles/1/0/0.png", null).status());
        servidor.configurarProvedorDeTiles(ProvedorDeTiles.deDiretorio(pastaTemporaria));
        assertEquals(404, requisitar("GET", "/tiles/1/0/0.png", null).status());
    }

    @Test
    void tilesPublicosFicamDesligadosPorPadraoEExigemOptInParaRede() throws IOException {
        AtomicBoolean redePermitida = new AtomicBoolean(true);
        servidor.configurarProvedorDeTilesPublicos((z, x, y, permitirRede) -> {
            redePermitida.set(permitirRede);
            return java.util.Optional.empty();
        });

        assertFalse(servidor.modoOnlineHabilitado());
        assertEquals(404, requisitar("GET", "/tiles/2/1/1.png", null).status());
        assertFalse(redePermitida.get());

        servidor.definirModoOnlineHabilitado(true);
        servidor.configurarProvedorDeTilesPublicos((z, x, y, permitirRede) -> {
            redePermitida.set(permitirRede);
            return java.util.Optional.of(new byte[] { 1, 2, 3 });
        });
        Resposta online = requisitar("GET", "/tiles/2/1/1.png", null);
        assertEquals(200, online.status());
        assertEquals("image/png", online.cabecalho("content-type"));
        assertTrue(redePermitida.get());
    }

    @Test
    void fonteOfflineManualTemPrioridadeSobreTilesPublicos() throws IOException {
        byte[] bytes = { 7, 7, 7 };
        Path tiles = Files.createDirectories(pastaTemporaria.resolve("2/1"));
        Files.write(tiles.resolve("1.png"), bytes);
        servidor.configurarProvedorDeTiles(ProvedorDeTiles.deDiretorio(pastaTemporaria));
        servidor.configurarProvedorDeTilesPublicos((z, x, y, permitirRede) -> {
            throw new AssertionError("O proxy não deve superar o pacote manual");
        });
        servidor.definirModoOnlineHabilitado(true);

        Resposta resposta = requisitar("GET", "/tiles/2/1/1.png", null);
        assertEquals(200, resposta.status());
        org.junit.jupiter.api.Assertions.assertArrayEquals(bytes, resposta.corpo());
    }

    @Test
    void rejeitaTraversalECoordenadasDeTileInvalidas() throws IOException {
        for (String caminho : List.of(
                "/tiles/1/../0/0.png",
                "/tiles/1/%2e%2e/0.png",
                "/tiles/1/2/3%2epng",
                "/tiles/1/2/3.jpg",
                "/tiles/23/0/0.png",
                "/tiles/-1/0/0.png",
                "/tiles/1/-1/0.png",
                "/tiles/1/2147483648/0.png",
                "/tiles/1/2/2147483648.png")) {
            assertEquals(404, requisitar("GET", caminho, null).status(), caminho);
        }
    }

    // ---------- utilitários ----------

    private record Resposta(int status, Map<String, String> cabecalhos, byte[] corpo) {
        String cabecalho(String nome) {
            return cabecalhos.get(nome.toLowerCase(Locale.ROOT));
        }
    }

    /** HTTP "cru" por socket, para o cliente não normalizar caminhos nem Host. */
    private Resposta requisitar(String metodo, String caminho, String host) throws IOException {
        int porta = servidor.enderecoDeEscuta().getPort();
        String hostEnviado = host != null ? host : "127.0.0.1:" + porta;
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), porta)) {
            socket.setSoTimeout(5000);
            String pedido = metodo + " " + caminho + " HTTP/1.1\r\n"
                    + "Host: " + hostEnviado + "\r\n"
                    + "Connection: close\r\n"
                    + "Content-Length: 0\r\n\r\n";
            socket.getOutputStream().write(pedido.getBytes(StandardCharsets.ISO_8859_1));
            socket.getOutputStream().flush();

            byte[] bytesResposta = socket.getInputStream().readAllBytes();
            String texto = new String(bytesResposta, StandardCharsets.ISO_8859_1);
            int fimDosCabecalhos = texto.indexOf("\r\n\r\n");
            String[] linhas = texto.substring(0, fimDosCabecalhos).split("\r\n");
            int status = Integer.parseInt(linhas[0].split(" ")[1]);
            Map<String, String> cabecalhos = new HashMap<>();
            for (int i = 1; i < linhas.length; i++) {
                int doisPontos = linhas[i].indexOf(':');
                cabecalhos.put(linhas[i].substring(0, doisPontos).toLowerCase(Locale.ROOT),
                        linhas[i].substring(doisPontos + 1).trim());
            }
            byte[] corpo = texto.substring(fimDosCabecalhos + 4).getBytes(StandardCharsets.ISO_8859_1);
            return new Resposta(status, cabecalhos, corpo);
        }
    }
}
