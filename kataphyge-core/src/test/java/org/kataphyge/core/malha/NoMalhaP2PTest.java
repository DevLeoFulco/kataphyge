package org.kataphyge.core.malha;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.TrustManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.kataphyge.core.api.ConfiguracaoMalha;
import org.kataphyge.core.api.EnvelopeEvento;
import org.kataphyge.core.api.FonteSegredoKeystore;
import org.kataphyge.core.api.IdentidadePublica;
import org.kataphyge.core.api.NivelPrevisibilidade;
import org.kataphyge.core.api.Papel;
import org.kataphyge.core.api.PayloadFluxoAgregado;
import org.kataphyge.core.api.PayloadRiscoDetectado;
import org.kataphyge.core.api.PeerConfiavel;
import org.kataphyge.core.api.RespostaReconciliacao;
import org.kataphyge.core.api.SerializadorEventos;
import org.kataphyge.core.api.TipoEvento;
import org.kataphyge.core.api.TipoRisco;
import org.kataphyge.core.auditoria.ServicoAuditoriaH2;
import org.kataphyge.core.eventos.SerializadorEventosJackson;
import org.kataphyge.core.persistencia.RepositorioEventosMalhaH2;
import org.kataphyge.core.seguranca.ContextoIdentidade;
import org.kataphyge.core.seguranca.GerenciadorIdentidadePkcs12;
import org.kataphyge.core.seguranca.RepositorioTruststoreH2;

class NoMalhaP2PTest {

    private static final SerializadorEventos SERIALIZADOR = new SerializadorEventosJackson();
    private static final String SENHA_TESTE = "Teste-Kataphyge-2026!";

    @TempDir
    Path diretorio;

    @Test
    void executaPareamentoMtlsSseAutorizacaoAuditoriaRevogacaoEReconciliacao() throws Exception {
        AtomicInteger eventosBinah = new AtomicInteger();
        AtomicInteger eventosGadar = new AtomicInteger();
        CountDownLatch recebidoBinah = new CountDownLatch(1);
        CountDownLatch recebidoGadar = new CountDownLatch(1);
        TesteNo tsaphah = criarNo("tsaphah", Papel.TSAPHAH, eventosBinah, null);
        TesteNo binah = criarNo("binah", Papel.BINAH, eventosBinah, null);
        TesteNo gadar = criarNo("gadar", Papel.GADAR, eventosGadar, recebidoGadar);
        binah.latchRecebimento = recebidoBinah;

        try {
            tentarSemPareamento(binah, gadar);
            assertTrue(gadar.auditoria.listarRegistros(0, 20).stream()
                    .anyMatch(registro -> registro.categoria().equals("MALHA_AUTORIZACAO_NEGADA")));

            PeerConfiavel parBinahNoTsaphah = parear(tsaphah, binah);
            PeerConfiavel parTsaphahNoBinah = parear(binah, tsaphah);
            parear(tsaphah, gadar);
            parear(gadar, tsaphah);

            CountDownLatch sseRecebido = new CountDownLatch(1);
            binah.no.assinarEventos(parTsaphahNoBinah, evento -> sseRecebido.countDown());
            publicarFluxo(tsaphah);
            assertTrue(recebidoBinah.await(10, TimeUnit.SECONDS));
            assertTrue(recebidoGadar.await(10, TimeUnit.SECONDS));
            assertTrue(sseRecebido.await(10, TimeUnit.SECONDS));
            assertEquals(1L, binah.eventos.cursoresConhecidos().get(tsaphah.identidade.instanciaId()));
            assertEquals(1L, gadar.eventos.cursoresConhecidos().get(tsaphah.identidade.instanciaId()));

            EnvelopeEvento papelIncorreto = new EnvelopeEvento(
                    "1.0", java.util.UUID.randomUUID(), tsaphah.identidade.instanciaId(),
                    Papel.TSAPHAH, TipoEvento.RISCO_DETECTADO, 2,
                    Instant.now(), Instant.now().plusSeconds(600),
                    new PayloadRiscoDetectado(TipoRisco.ALAGAMENTO, NivelPrevisibilidade.ALTA,
                            -23.55, -46.63, 100, Instant.now()));
            HttpResponse<byte[]> rejeitada = enviarDiretamente(tsaphah, parBinahNoTsaphah, papelIncorreto);
            assertEquals(403, rejeitada.statusCode());
            assertEquals(1L, binah.eventos.cursoresConhecidos().get(tsaphah.identidade.instanciaId()));
            var violacoes = binah.auditoria.listarRegistros(0, 20);
            assertTrue(violacoes.stream()
                    .anyMatch(registro -> registro.categoria().equals("MALHA_AUTORIZACAO_NEGADA")));
            assertFalse(violacoes.get(0).resumoMetadados().contains("ALAGAMENTO"));

            int portaBinah = binah.no.portaEscuta();
            binah.no.close();
            Thread.sleep(200);

            for (int sequencia = 2; sequencia <= 4; sequencia++) {
                EnvelopeEvento evento = criarFluxo(tsaphah);
                assertThrows(java.io.IOException.class, () -> tsaphah.no.publicar(evento));
            }
            binah.criarTransporte(portaBinah);

            PeerConfiavel parTsaphah = binah.truststore.listarPeersConfiaveis().stream()
                    .filter(peer -> peer.instanciaId().equals(tsaphah.identidade.instanciaId()))
                    .findFirst().orElseThrow();
            RespostaReconciliacao reconciliacao = binah.no.reconciliar(parTsaphah);
            assertFalse(reconciliacao.ehSnapshot());
            assertEquals(List.of(2L, 3L, 4L), reconciliacao.eventos().stream()
                    .map(EnvelopeEvento::sequenciaLocal).toList());
            assertEquals(4L, binah.eventos.cursoresConhecidos().get(tsaphah.identidade.instanciaId()));
            assertEquals(4, eventosBinah.get());

            TesteNo emissorRetido = criarNo(
                    "emissor-retido", Papel.TSAPHAH, new AtomicInteger(), null);
            try {
                Instant agora = Instant.now();
                EnvelopeEvento antigo = emissorRetido.eventos.registrarProprio(
                        emissorRetido.identidade.instanciaId(), Papel.TSAPHAH,
                        TipoEvento.FLUXO_AGREGADO, agora.minus(java.time.Duration.ofDays(31)),
                        agora.plusSeconds(86_400),
                        new PayloadFluxoAgregado(-23.55, -46.63, 100,
                                agora.minusSeconds(60), agora, 5));
                PeerConfiavel antigoEmBinah = parear(binah, emissorRetido);
                parear(emissorRetido, binah);
                RespostaReconciliacao respostaSnapshot = binah.no.reconciliar(antigoEmBinah);
                assertTrue(respostaSnapshot.ehSnapshot());
                assertEquals(1L, binah.eventos.cursoresConhecidos()
                        .get(emissorRetido.identidade.instanciaId()));
                assertTrue(respostaSnapshot.snapshot().eventos().stream()
                        .anyMatch(evento -> evento.eventId().equals(antigo.eventId())));
            } finally {
                emissorRetido.close();
            }

            binah.truststore.revogar(tsaphah.identidade.instanciaId());
            EnvelopeEvento aposRevogacao = criarFluxo(tsaphah);
            assertThrows(java.io.IOException.class, () -> tsaphah.no.publicar(aposRevogacao));
            assertEquals(4L, binah.eventos.cursoresConhecidos().get(tsaphah.identidade.instanciaId()));
        } finally {
            tsaphah.close();
            binah.close();
            gadar.close();
        }
    }

    @Test
    void configuracaoBloqueiaBindLanSemOptIn() {
        assertThrows(IllegalArgumentException.class, () -> new ConfiguracaoMalha("0.0.0.0", 0, false));
        assertThrows(IllegalArgumentException.class, () -> new ConfiguracaoMalha("192.168.1.20", 0, false));
        assertThrows(IllegalArgumentException.class,
                () -> new ConfiguracaoMalha("peer.example.invalid", 0, false));
        assertEquals("127.0.0.1", new ConfiguracaoMalha(0).hostEscuta());
        assertTrue(new ConfiguracaoMalha("0.0.0.0", 0, true).permitirLan());
    }

    private void tentarSemPareamento(TesteNo cliente, TesteNo servidor) throws Exception {
        ContextoIdentidade identidade = new GerenciadorIdentidadePkcs12()
                .abrirContexto(cliente.keystore, cliente.papel, cliente.fonte);
        TrustManager permissivoSomenteParaPareamento =
                new TrustManagerMalha(new GerenciadorIdentidadePkcs12(),
                        cliente.truststore, null, true, cliente.auditoria);
        HttpClient http = criarCliente(identidade, permissivoSomenteParaPareamento);
        EnvelopeEvento evento = criarFluxo(cliente);
        HttpRequest pedido = HttpRequest.newBuilder(URI.create(
                        "https://127.0.0.1:" + servidor.no.portaEscuta() + "/malha/eventos"))
                .timeout(java.time.Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(SERIALIZADOR.serializar(evento)))
                .build();
        assertThrows(java.io.IOException.class,
                () -> http.send(pedido, HttpResponse.BodyHandlers.ofByteArray()));
        assertEquals(0, servidor.eventos.cursoresConhecidos().getOrDefault(
                cliente.identidade.instanciaId(), 0L));
    }

    private PeerConfiavel parear(TesteNo origem, TesteNo destino) throws Exception {
        IdentidadePublica apresentada = origem.no.obterCertificadoRemoto("127.0.0.1", destino.no.portaEscuta());
        assertEquals(destino.identidade.fingerprintSha256(), apresentada.fingerprintSha256());
        return origem.no.confirmarPareamento("127.0.0.1", destino.no.portaEscuta(),
                destino.papel, apresentada.fingerprintSha256());
    }

    private HttpResponse<byte[]> enviarDiretamente(
            TesteNo remetente, PeerConfiavel peer, EnvelopeEvento evento) throws Exception {
        ContextoIdentidade identidade = new GerenciadorIdentidadePkcs12()
                .abrirContexto(remetente.keystore, remetente.papel, remetente.fonte);
        TrustManager trust = new TrustManagerMalha(
                new GerenciadorIdentidadePkcs12(), remetente.truststore, peer, false, remetente.auditoria);
        HttpClient cliente = criarCliente(identidade, trust);
        HttpRequest pedido = HttpRequest.newBuilder(
                        URI.create("https://127.0.0.1:" + peer.porta() + "/malha/eventos"))
                .timeout(java.time.Duration.ofSeconds(10))
                .header("Content-Type", "application/json; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofByteArray(SERIALIZADOR.serializar(evento)))
                .build();
        return cliente.send(pedido, HttpResponse.BodyHandlers.ofByteArray());
    }

    private static HttpClient criarCliente(ContextoIdentidade identidade, TrustManager trust)
            throws Exception {
        SSLContext tls = SSLContext.getInstance("TLS");
        tls.init(identidade.keyManagers(), new TrustManager[] { trust }, new SecureRandom());
        SSLParameters parametros = tls.getDefaultSSLParameters();
        parametros.setProtocols(new String[] { "TLSv1.3", "TLSv1.2" });
        parametros.setEndpointIdentificationAlgorithm(null);
        return HttpClient.newBuilder().sslContext(tls).sslParameters(parametros)
                .connectTimeout(java.time.Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1).build();
    }

    private TesteNo criarNo(
            String nome, Papel papel, AtomicInteger totalRecebidos, CountDownLatch latch) throws Exception {
        Path raiz = diretorio.resolve(nome);
        FonteSegredoKeystore fonte = () -> SENHA_TESTE.toCharArray();
        Path keystore = raiz.resolve("identidade.p12");
        IdentidadePublica identidade = new GerenciadorIdentidadePkcs12()
                .abrirOuCriar(keystore, papel, fonte);
        RepositorioTruststoreH2 truststore = new RepositorioTruststoreH2();
        truststore.inicializar(raiz.resolve("truststore"));
        RepositorioEventosMalhaH2 eventos = new RepositorioEventosMalhaH2(SERIALIZADOR);
        eventos.inicializar(raiz.resolve("eventos"));
        ServicoAuditoriaH2 auditoria = new ServicoAuditoriaH2();
        auditoria.inicializar(raiz.resolve("auditoria"), keystore, papel, fonte);
        TesteNo no = new TesteNo(papel, identidade, fonte,
                keystore, truststore, eventos, auditoria, totalRecebidos, latch);
        no.criarTransporte(0);
        return no;
    }

    private static void publicarFluxo(TesteNo no) throws Exception {
        EnvelopeEvento evento = criarFluxo(no);
        no.no.publicar(evento);
    }

    private static EnvelopeEvento criarFluxo(TesteNo no) throws Exception {
        Instant fim = Instant.now();
        return no.eventos.registrarProprio(no.identidade.instanciaId(), no.papel,
                TipoEvento.FLUXO_AGREGADO, fim.minusSeconds(1), fim.plusSeconds(600),
                new PayloadFluxoAgregado(-23.55, -46.63, 100, fim.minusSeconds(60), fim, 5));
    }

    private final class TesteNo implements AutoCloseable {
        private final Papel papel;
        private final IdentidadePublica identidade;
        private final FonteSegredoKeystore fonte;
        private final Path keystore;
        private final RepositorioTruststoreH2 truststore;
        private final RepositorioEventosMalhaH2 eventos;
        private final ServicoAuditoriaH2 auditoria;
        private final AtomicInteger totalRecebidos;
        private CountDownLatch latchRecebimento;
        private NoMalhaP2PHttps no;

        TesteNo(
                Papel papel,
                IdentidadePublica identidade,
                FonteSegredoKeystore fonte,
                Path keystore,
                RepositorioTruststoreH2 truststore,
                RepositorioEventosMalhaH2 eventos,
                ServicoAuditoriaH2 auditoria,
                AtomicInteger totalRecebidos,
                CountDownLatch latch) {
            this.papel = papel;
            this.identidade = identidade;
            this.fonte = fonte;
            this.keystore = keystore;
            this.truststore = truststore;
            this.eventos = eventos;
            this.auditoria = auditoria;
            this.totalRecebidos = totalRecebidos;
            latchRecebimento = latch;
        }

        void criarTransporte(int porta) throws Exception {
            no = new NoMalhaP2PHttps(SERIALIZADOR);
            no.iniciar(new ConfiguracaoMalha("127.0.0.1", porta, false),
                    keystore, papel, fonte, truststore, eventos, auditoria,
                    evento -> {
                        totalRecebidos.incrementAndGet();
                        if (latchRecebimento != null) {
                            latchRecebimento.countDown();
                        }
                    });
        }

        @Override
        public void close() throws Exception {
            if (no != null) {
                no.close();
            }
            auditoria.close();
            truststore.close();
            eventos.close();
        }
    }
}
