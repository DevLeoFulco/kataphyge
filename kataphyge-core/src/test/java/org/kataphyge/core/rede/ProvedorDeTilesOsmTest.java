package org.kataphyge.core.rede;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.http.HttpRequest;
import java.lang.module.ModuleFinder;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.kataphyge.core.api.ProvedorDeTilesPublicos;

class ProvedorDeTilesOsmTest {

    private static final byte[] PNG = {
        (byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1, 2, 3
    };
    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-12-22T12:00:00Z"), ZoneOffset.UTC);

    @TempDir
    Path cache;

    @Test
    void validaIntervaloECoordenadasXYZAntesDeConsultarTransporte() throws Exception {
        ProvedorDeTilesOsm provedor = novoProvedor(cache, (z, x, y) -> {
            throw new AssertionError("Transporte não deveria ser chamado");
        });

        assertThrows(IllegalArgumentException.class, () -> provedor.obterTile(-1, 0, 0, true));
        assertThrows(IllegalArgumentException.class, () -> provedor.obterTile(20, 0, 0, true));
        assertThrows(IllegalArgumentException.class, () -> provedor.obterTile(0, 1, 0, true));
        assertThrows(IllegalArgumentException.class, () -> provedor.obterTile(4, 16, 0, true));
        assertThrows(IllegalArgumentException.class, () -> provedor.obterTile(4, 0, 16, true));
        assertEquals(Optional.empty(), provedor.obterTile(0, 0, 0, false));
    }

    @Test
    void persisteTilesETentaRedeUmaUnicaVezEnquantoCacheEstaValido() throws Exception {
        AtomicInteger requisicoes = new AtomicInteger();
        TransporteTiles transporte = (z, x, y) -> {
            requisicoes.incrementAndGet();
            return new RespostaTile(200, "image/png", "max-age=3600", "", PNG);
        };
        ProvedorDeTilesOsm primeiro = novoProvedor(cache, transporte);

        assertArrayEquals(PNG, primeiro.obterTile(3, 4, 5, true).orElseThrow());
        ProvedorDeTilesOsm reiniciado = novoProvedor(cache, (z, x, y) -> {
            throw new AssertionError("O cache persistente deveria atender a requisição");
        });
        assertArrayEquals(PNG, reiniciado.obterTile(3, 4, 5, false).orElseThrow());
        assertEquals(1, requisicoes.get());
    }

    @Test
    void modoOfflineRetornaVazioSemCacheERecusaRespostaQueNaoSejaPngValido() throws Exception {
        ProvedorDeTilesOsm offline = novoProvedor(cache, (z, x, y) -> {
            throw new AssertionError("Modo offline não deve acessar a rede");
        });
        assertEquals(Optional.empty(), offline.obterTile(1, 0, 0, false));

        ProvedorDeTilesOsm contentTypeInvalido = novoProvedor(cache, (z, x, y) ->
                new RespostaTile(200, "text/html", "max-age=3600", "", PNG));
        assertThrows(java.io.IOException.class, () -> contentTypeInvalido.obterTile(1, 0, 0, true));

        ProvedorDeTilesOsm assinaturaInvalida = novoProvedor(cache, (z, x, y) ->
                new RespostaTile(200, "image/png", "max-age=3600", "", new byte[] { 1, 2, 3 }));
        assertThrows(java.io.IOException.class, () -> assinaturaInvalida.obterTile(1, 1, 0, true));

        byte[] gigante = new byte[ProvedorDeTilesOsm.MAX_TILE_BYTES + 1];
        System.arraycopy(PNG, 0, gigante, 0, PNG.length);
        ProvedorDeTilesOsm respostaGigante = novoProvedor(cache, (z, x, y) ->
                new RespostaTile(200, "image/png", "max-age=3600", "", gigante));
        assertThrows(java.io.IOException.class, () -> respostaGigante.obterTile(1, 0, 1, true));
    }

    @Test
    void bloqueiaDnsPrivadoReservadoEIpv4MapeadoMasAceitaEnderecoPublico() throws Exception {
        assertFalse(ClienteHttpOsm.enderecoPublico(InetAddress.getByName("127.0.0.1")));
        assertFalse(ClienteHttpOsm.enderecoPublico(InetAddress.getByName("10.10.0.1")));
        assertFalse(ClienteHttpOsm.enderecoPublico(InetAddress.getByName("169.254.1.2")));
        assertFalse(ClienteHttpOsm.enderecoPublico(InetAddress.getByName("224.0.0.1")));
        assertFalse(ClienteHttpOsm.enderecoPublico(
                Inet6Address.getByAddress(null, ipv6(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xff, 0xff,
                        192, 168, 1, 1), -1)));
        assertFalse(ClienteHttpOsm.enderecoPublico(
                Inet6Address.getByAddress(null, ipv6(0, 0x64, 0xff, 0x9b, 0, 1), -1)));
        assertTrue(ClienteHttpOsm.enderecoPublico(InetAddress.getByName("8.8.8.8")));
    }

    @Test
    void montaSomenteGetHttpsComHostEUserAgentFixos() {
        HttpRequest pedido = ClienteHttpOsm.criarPedido(19, 524287, 262143);
        assertEquals("GET", pedido.method());
        assertEquals("https", pedido.uri().getScheme());
        assertEquals("tile.openstreetmap.org", pedido.uri().getHost());
        assertEquals("Kataphyge/0.1 (desktop-cartografico)",
                pedido.headers().firstValue("User-Agent").orElseThrow());
    }

    @Test
    void rejeitaHostNaoIncluidoNaAllowlistSemResolver() {
        assertThrows(java.io.IOException.class,
                () -> ClienteHttpOsm.validarDns(host -> {
                    throw new AssertionError("Host inválido não deve ser resolvido");
                }, "127.0.0.1"));
    }

    @Test
    void jpmsExportaSomenteApiERegistraOProvedorInterno() {
        var descritor = ModuleFinder.of(Path.of("target", "classes"))
                .find("org.kataphyge.core").orElseThrow().descriptor();
        assertEquals(java.util.Set.of("org.kataphyge.core.api"),
                descritor.exports().stream().map(exportacao -> exportacao.source())
                        .collect(java.util.stream.Collectors.toSet()));
        assertTrue(descritor.uses().contains("org.kataphyge.core.api.ProvedorDeTilesPublicos"));
        assertTrue(descritor.provides().stream().anyMatch(servico ->
                servico.service().equals("org.kataphyge.core.api.ProvedorDeTilesPublicos")
                        && servico.providers().equals(java.util.List.of(
                                "org.kataphyge.core.rede.ProvedorDeTilesOsm"))));
    }

    private static ProvedorDeTilesOsm novoProvedor(Path raiz, TransporteTiles transporte) {
        return new ProvedorDeTilesOsm(raiz, transporte, CLOCK);
    }

    private static byte[] ipv6(int... octetos) {
        byte[] resultado = new byte[16];
        for (int i = 0; i < octetos.length; i++) {
            resultado[i] = (byte) octetos[i];
        }
        return resultado;
    }
}
