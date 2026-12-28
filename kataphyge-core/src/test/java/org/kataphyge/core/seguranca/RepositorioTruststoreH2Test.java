package org.kataphyge.core.seguranca;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.kataphyge.core.api.IdentidadePublica;
import org.kataphyge.core.api.Papel;

class RepositorioTruststoreH2Test {

    private static final char[] SENHA = "Senha-forte-Kataphyge-2026!".toCharArray();

    @TempDir
    Path diretorio;

    @Test
    void pareiaSomenteComFingerprintConfirmadoEPapelCorretoERevogaLocalmente() throws Exception {
        GerenciadorIdentidadePkcs12 gerenciador = new GerenciadorIdentidadePkcs12();
        IdentidadePublica peer = gerenciador.abrirOuCriar(
                diretorio.resolve("peer.p12"), Papel.TSAPHAH, senha());
        IdentidadePublica outroPeer = gerenciador.abrirOuCriar(
                diretorio.resolve("outro-peer.p12"), Papel.TSAPHAH, senha());
        try (RepositorioTruststoreH2 truststore = new RepositorioTruststoreH2()) {
            truststore.inicializar(diretorio.resolve("truststore"));
            assertEquals(peer, truststore.iniciarPareamento(peer.certificadoDer(), Papel.TSAPHAH));
            assertThrows(java.io.IOException.class,
                    () -> truststore.iniciarPareamento(peer.certificadoDer(), Papel.BINAH));
            assertThrows(java.io.IOException.class, () -> truststore.confirmarPareamento(
                    peer.certificadoDer(), "peer.local", 4321, Papel.TSAPHAH, "00".repeat(32)));

            var fixado = truststore.confirmarPareamento(peer.certificadoDer(),
                    "peer.local", 4321, Papel.TSAPHAH, peer.fingerprintSha256());
            assertEquals(peer.instanciaId(), fixado.instanciaId());
            assertEquals(1, truststore.listarPeersConfiaveis().size());
            assertTrue(truststore.verificarCertificado(
                    peer.certificadoDer(), peer.instanciaId(), Papel.TSAPHAH));
            assertFalse(truststore.verificarCertificado(
                    outroPeer.certificadoDer(), peer.instanciaId(), Papel.TSAPHAH));

            byte[] adulterado = peer.certificadoDer();
            adulterado[adulterado.length - 1] ^= 1;
            assertThrows(java.io.IOException.class, () -> truststore.iniciarPareamento(
                    adulterado, Papel.TSAPHAH));

            truststore.revogar(peer.instanciaId());
            assertTrue(truststore.listarPeersConfiaveis().isEmpty());
            assertFalse(truststore.verificarCertificado(
                    peer.certificadoDer(), peer.instanciaId(), Papel.TSAPHAH));
            assertThrows(java.io.IOException.class, () -> truststore.iniciarPareamento(
                    peer.certificadoDer(), Papel.TSAPHAH));
        }
    }

    @Test
    void papelIncorretoECertificadoDeOutroPeerNaoPassamNoPinning() throws Exception {
        GerenciadorIdentidadePkcs12 gerenciador = new GerenciadorIdentidadePkcs12();
        IdentidadePublica tsaphah = gerenciador.abrirOuCriar(
                diretorio.resolve("tsaphah.p12"), Papel.TSAPHAH, senha());
        IdentidadePublica binah = gerenciador.abrirOuCriar(
                diretorio.resolve("binah.p12"), Papel.BINAH, senha());
        try (RepositorioTruststoreH2 truststore = new RepositorioTruststoreH2()) {
            truststore.inicializar(diretorio.resolve("truststore"));
            assertThrows(java.io.IOException.class, () -> truststore.iniciarPareamento(
                    tsaphah.certificadoDer(), Papel.BINAH));
            truststore.confirmarPareamento(tsaphah.certificadoDer(),
                    "127.0.0.1", 9000, Papel.TSAPHAH, tsaphah.fingerprintSha256());
            assertFalse(truststore.verificarCertificado(
                    binah.certificadoDer(), tsaphah.instanciaId(), Papel.TSAPHAH));
        }
    }

    private static org.kataphyge.core.api.FonteSegredoKeystore senha() {
        return () -> SENHA.clone();
    }
}
