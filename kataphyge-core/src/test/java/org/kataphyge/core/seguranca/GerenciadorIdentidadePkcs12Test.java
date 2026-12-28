package org.kataphyge.core.seguranca;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.kataphyge.core.api.IdentidadePublica;
import org.kataphyge.core.api.Papel;

class GerenciadorIdentidadePkcs12Test {

    private static final char[] SENHA = "Senha-forte-Kataphyge-2026!".toCharArray();

    @TempDir
    Path diretorio;

    private final GerenciadorIdentidadePkcs12 gerenciador = new GerenciadorIdentidadePkcs12();

    @Test
    void criaReabreLimpaSenhaEIncluiUrnsNoSan() throws Exception {
        Path arquivo = diretorio.resolve("identidade.p12");
        char[] senhaRecebida = SENHA.clone();
        IdentidadePublica primeira = gerenciador.abrirOuCriar(
                arquivo, Papel.TSAPHAH, () -> senhaRecebida);

        assertTrue(Arrays.stream(toObjects(senhaRecebida)).allMatch(caractere -> caractere == '\0'));
        assertTrue(java.nio.file.Files.isRegularFile(arquivo));
        assertTrue(java.nio.file.Files.isRegularFile(diretorio.resolve("identidade.p12.salt")));
        assertFalse(primeira.fingerprintSha256().isBlank());

        IdentidadePublica reaberta = gerenciador.abrirOuCriar(arquivo, Papel.TSAPHAH, senha());
        assertEquals(primeira.instanciaId(), reaberta.instanciaId());
        assertEquals(primeira.fingerprintSha256(), reaberta.fingerprintSha256());
        assertArrayEquals(primeira.certificadoDer(), reaberta.certificadoDer());

        X509Certificate certificado = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new java.io.ByteArrayInputStream(primeira.certificadoDer()));
        List<?> nomes = certificado.getSubjectAlternativeNames().stream()
                .filter(san -> san.get(0).equals(6))
                .map(san -> san.get(1))
                .toList();
        assertTrue(nomes.contains("urn:kataphyge:instancia:" + primeira.instanciaId()));
        assertTrue(nomes.contains("urn:kataphyge:papel:TSAPHAH"));
        assertEquals(primeira, gerenciador.validarCertificado(primeira.certificadoDer()));
    }

    @Test
    void senhaIncorretaFalhaERotacaoPreservaInstanciaMasTrocaFingerprint() throws Exception {
        Path arquivo = diretorio.resolve("identidade.p12");
        IdentidadePublica original = gerenciador.abrirOuCriar(arquivo, Papel.GADAR, senha());
        java.io.IOException erro = assertThrows(java.io.IOException.class,
                () -> gerenciador.consultarIdentidade(arquivo,
                        () -> "Senha-incorreta-2026!".toCharArray()));
        assertTrue(erro.getMessage().contains("Senha incorreta"));

        IdentidadePublica rotacionada = gerenciador.rotacionar(arquivo, Papel.GADAR, senha());
        assertEquals(original.instanciaId(), rotacionada.instanciaId());
        assertNotEquals(original.fingerprintSha256(), rotacionada.fingerprintSha256());
    }

    @Test
    void rejeitaSenhaAbaixoDoMinimoEAcessoComPapelDivergente() throws Exception {
        Path arquivo = diretorio.resolve("identidade.p12");
        char[] curta = "curta".toCharArray();
        assertThrows(java.io.IOException.class,
                () -> gerenciador.abrirOuCriar(arquivo, Papel.BINAH, () -> curta));
        assertTrue(Arrays.stream(toObjects(curta)).allMatch(caractere -> caractere == '\0'));

        gerenciador.abrirOuCriar(arquivo, Papel.BINAH, senha());
        assertThrows(java.io.IOException.class,
                () -> gerenciador.abrirOuCriar(arquivo, Papel.TSAPHAH, senha()));
    }

    private static org.kataphyge.core.api.FonteSegredoKeystore senha() {
        return () -> SENHA.clone();
    }

    private static Character[] toObjects(char[] valores) {
        Character[] resultado = new Character[valores.length];
        for (int i = 0; i < valores.length; i++) {
            resultado[i] = valores[i];
        }
        return resultado;
    }
}
