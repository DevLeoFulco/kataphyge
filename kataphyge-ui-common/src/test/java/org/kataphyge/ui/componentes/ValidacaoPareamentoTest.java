package org.kataphyge.ui.componentes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.kataphyge.core.api.Papel;

class ValidacaoPareamentoTest {

    @Test
    void aceitaHostnamesIpv4EIpv6SemInterpretarUrl() {
        assertEquals("peer.example.org", ValidacaoPareamento.host(" peer.example.org "));
        assertEquals("127.0.0.1", ValidacaoPareamento.host("127.0.0.1"));
        assertEquals("::1", ValidacaoPareamento.host("[::1]"));
        assertThrows(IllegalArgumentException.class,
                () -> ValidacaoPareamento.host("https://peer.example.org"));
        assertThrows(IllegalArgumentException.class,
                () -> ValidacaoPareamento.host("256.2.3.4"));
    }

    @Test
    void validaPortaDePareamentoERejeitaValoresForaDaFaixa() {
        assertEquals(65535, ValidacaoPareamento.porta("65535"));
        assertThrows(IllegalArgumentException.class, () -> ValidacaoPareamento.porta("1"));
        assertThrows(IllegalArgumentException.class, () -> ValidacaoPareamento.porta("65536"));
        assertThrows(IllegalArgumentException.class, () -> ValidacaoPareamento.porta("abc"));
    }

    @Test
    void normalizaSomenteFingerprintSha256Completo() {
        String fingerprint = "00112233445566778899AABBCCDDEEFF00112233445566778899AABBCCDDEEFF";
        assertEquals("00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:"
                        + "00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF",
                ValidacaoPareamento.fingerprint(fingerprint));
        assertThrows(IllegalArgumentException.class, () -> ValidacaoPareamento.fingerprint("AB:CD"));
        assertThrows(IllegalArgumentException.class,
                () -> ValidacaoPareamento.fingerprint("00".repeat(31) + "GG"));
    }

    @Test
    void exigePapelConhecidoDoCatalogo() {
        assertEquals(Papel.BINAH, ValidacaoPareamento.papel("BINAH"));
        assertThrows(IllegalArgumentException.class, () -> ValidacaoPareamento.papel("TSAPHAAH"));
    }
}
