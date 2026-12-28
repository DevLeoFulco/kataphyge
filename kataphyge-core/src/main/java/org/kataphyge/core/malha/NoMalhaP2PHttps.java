package org.kataphyge.core.malha;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsExchange;
import com.sun.net.httpserver.HttpsParameters;
import com.sun.net.httpserver.HttpsServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;
import javax.net.ssl.TrustManager;
import org.kataphyge.core.api.ConfiguracaoMalha;
import org.kataphyge.core.api.EnvelopeEvento;
import org.kataphyge.core.api.FonteSegredoKeystore;
import org.kataphyge.core.api.IdentidadePublica;
import org.kataphyge.core.api.NoMalhaP2P;
import org.kataphyge.core.api.OuvinteEventosMalha;
import org.kataphyge.core.api.Papel;
import org.kataphyge.core.api.PeerConfiavel;
import org.kataphyge.core.api.RepositorioEventosMalha;
import org.kataphyge.core.api.RepositorioTruststore;
import org.kataphyge.core.api.RequisicaoReconciliacao;
import org.kataphyge.core.api.RespostaReconciliacao;
import org.kataphyge.core.api.SerializadorEventos;
import org.kataphyge.core.api.ServicoAuditoria;
import org.kataphyge.core.api.SnapshotEstado;
import org.kataphyge.core.api.TipoEvento;
import org.kataphyge.core.eventos.SerializadorEventosJackson;
import org.kataphyge.core.seguranca.ContextoIdentidade;
import org.kataphyge.core.seguranca.GerenciadorIdentidadePkcs12;

public final class NoMalhaP2PHttps implements NoMalhaP2P {

    private static final int LIMITE_CORPO = 1_048_576;
    private static final int LIMITE_CERTIFICADO_JSON = 1_500_000;
    private static final Duration PRAZO_CONEXAO = Duration.ofSeconds(5);
    private static final Duration PRAZO_REQUISICAO = Duration.ofSeconds(15);
    private static final Pattern JSON_PAREAMENTO = Pattern.compile(
            "\\{\"certificadoDer\":\"([A-Za-z0-9+/=]+)\","
                    + "\"fingerprintSha256\":\"([0-9A-F ]{71})\","
                    + "\"instanciaId\":\"([0-9a-fA-F-]{36})\","
                    + "\"papel\":\"(TSAPHAH|BINAH|GADAR)\"\\}");
    private static final System.Logger LOG = System.getLogger(NoMalhaP2PHttps.class.getName());

    private final GerenciadorIdentidadePkcs12 gerenciadorIdentidade = new GerenciadorIdentidadePkcs12();
    private final SerializadorEventos serializador;
    private final Semaphore limiteStreams = new Semaphore(32);
    private final List<AssinaturaSse> assinaturasServidor = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final ConcurrentMap<java.util.UUID, Thread> threadsCliente = new ConcurrentHashMap<>();
    private final ConcurrentMap<java.util.UUID, InputStream> streamsCliente = new ConcurrentHashMap<>();
    private final ScheduledExecutorService temporizadores = Executors.newScheduledThreadPool(2);

    private volatile boolean iniciado;
    private volatile boolean fechado;
    private ConfiguracaoMalha configuracao;
    private ContextoIdentidade contexto;
    private Papel papelLocal;
    private RepositorioTruststore truststore;
    private RepositorioEventosMalha eventos;
    private ServicoAuditoria auditoria;
    private OuvinteEventosMalha ouvinte;
    private ExecutorService executor;
    private HttpsServer servidorOperacional;
    private HttpsServer servidorPareamento;
    private int portaOperacional = -1;
    private int portaPareamento = -1;

    public NoMalhaP2PHttps() {
        this(SerializadorEventos.carregar());
    }

    NoMalhaP2PHttps(SerializadorEventos serializador) {
        this.serializador = Objects.requireNonNull(serializador, "serializador");
    }

    @Override
    public synchronized void iniciar(
            ConfiguracaoMalha config,
            java.nio.file.Path arquivoKeystore,
            Papel papel,
            FonteSegredoKeystore fonteSegredo,
            RepositorioTruststore repositorioTruststore,
            RepositorioEventosMalha repositorioEventos,
            ServicoAuditoria servicoAuditoria,
            OuvinteEventosMalha callback) throws IOException {
        if (iniciado || fechado) {
            throw new IOException("Nó P2P já foi iniciado ou encerrado");
        }
        configuracao = Objects.requireNonNull(config, "configuracao");
        papelLocal = Objects.requireNonNull(papel, "papel");
        truststore = Objects.requireNonNull(repositorioTruststore, "truststore");
        eventos = Objects.requireNonNull(repositorioEventos, "eventos");
        auditoria = Objects.requireNonNull(servicoAuditoria, "auditoria");
        ouvinte = Objects.requireNonNull(callback, "ouvinte");
        contexto = gerenciadorIdentidade.abrirContexto(arquivoKeystore, papel, fonteSegredo);
        executor = Executors.newVirtualThreadPerTaskExecutor();

        try {
            SSLContext contextoPareamento = criarContextoTls(
                    new TrustManagerMalha(gerenciadorIdentidade, truststore, null, true, auditoria));
            SSLContext contextoOperacional = criarContextoTls(
                    new TrustManagerMalha(gerenciadorIdentidade, truststore, null, false, auditoria));
            servidorOperacional = criarServidor(config.porta(), contextoOperacional);
            portaOperacional = servidorOperacional.getAddress().getPort();
            if (portaOperacional >= 65_535) {
                throw new IOException("Não há porta disponível para o listener de pareamento adjacente");
            }
            servidorPareamento = criarServidor(portaOperacional + 1, contextoPareamento);
            portaPareamento = servidorPareamento.getAddress().getPort();
            servidorOperacional.start();
            servidorPareamento.start();
            iniciado = true;
        } catch (IOException | RuntimeException e) {
            pararServidores();
            executor.shutdownNow();
            executor = null;
            if (e instanceof IOException io) {
                throw io;
            }
            throw new IOException("Não foi possível iniciar listeners HTTPS mTLS", e);
        }
    }

    @Override
    public int portaEscuta() {
        exigirIniciado();
        return portaOperacional;
    }

    @Override
    public int portaPareamentoEscuta() {
        exigirIniciado();
        return portaPareamento;
    }

    @Override
    public IdentidadePublica obterCertificadoRemoto(String host, int porta) throws IOException {
        exigirIniciado();
        URI uri = uri(host, portaPareamento(porta), "/malha/pareamento");
        HttpClient cliente = criarCliente(
                new TrustManagerMalha(gerenciadorIdentidade, truststore, null, true, auditoria));
        HttpRequest pedido = HttpRequest.newBuilder(uri)
                .timeout(PRAZO_REQUISICAO)
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<InputStream> resposta = enviar(cliente, pedido);
        try (InputStream corpo = resposta.body()) {
            exigirStatus(resposta.statusCode(), 200, "pareamento");
            validarCertificadoSessao(resposta.sslSession(), null, true);
            byte[] bytes = lerLimitado(corpo, LIMITE_CERTIFICADO_JSON);
            IdentidadePublica publicada = lerIdentidadePareamento(bytes);
            IdentidadePublica tls = identidadeSessao(resposta.sslSession());
            if (!java.security.MessageDigest.isEqual(publicada.certificadoDer(), tls.certificadoDer())) {
                throw new IOException("Certificado JSON não corresponde ao certificado TLS apresentado");
            }
            return publicada;
        }
    }

    @Override
    public PeerConfiavel confirmarPareamento(
            String host, int porta, Papel papelEsperado, String fingerprintConfirmado)
            throws IOException {
        IdentidadePublica identidade = obterCertificadoRemoto(host, porta);
        return truststore.confirmarPareamento(identidade.certificadoDer(), host, porta,
                papelEsperado, fingerprintConfirmado);
    }

    @Override
    public void publicar(EnvelopeEvento evento) throws IOException {
        exigirIniciado();
        Objects.requireNonNull(evento, "evento");
        if (!evento.origemInstanciaId().equals(contexto.identidade().instanciaId())
                || evento.papelOrigem() != papelLocal || !papelPodePublicar(papelLocal, evento.tipoEvento())) {
            throw new IOException("Evento próprio não corresponde à identidade e ao papel local");
        }

        byte[] corpo = serializador.serializar(evento);
        List<PeerConfiavel> peers = truststore.listarPeersConfiaveis();
        ArrayList<IOException> falhas = new ArrayList<>();
        for (PeerConfiavel peer : peers) {
            try {
                SSLContext tls = criarContextoTls(
                        new TrustManagerMalha(gerenciadorIdentidade, truststore, peer, false, auditoria));
                HttpClient cliente = criarClienteComContexto(tls);
                HttpRequest pedido = HttpRequest.newBuilder(
                                uri(peer.host(), peer.porta(), "/malha/eventos"))
                        .timeout(PRAZO_REQUISICAO)
                        .header("Content-Type", "application/json; charset=utf-8")
                        .POST(HttpRequest.BodyPublishers.ofByteArray(corpo))
                        .build();
                HttpResponse<InputStream> resposta = enviar(cliente, pedido);
                try (InputStream respostaCorpo = resposta.body()) {
                    validarCertificadoSessao(resposta.sslSession(), peer, false);
                    lerLimitado(respostaCorpo, LIMITE_CORPO);
                    exigirStatus(resposta.statusCode(), 204, "publicação");
                }
            } catch (IOException e) {
                falhas.add(new IOException("Falha ao publicar para peer " + peer.instanciaId(), e));
            }
        }
        transmitirLocalmente(evento);
        if (!falhas.isEmpty()) {
            IOException falha = new IOException("Publicação falhou para " + falhas.size() + " peer(s)");
            falhas.forEach(falha::addSuppressed);
            throw falha;
        }
    }

    @Override
    public RespostaReconciliacao reconciliar(PeerConfiavel peer) throws IOException {
        exigirIniciado();
        validarPeerConfiavel(peer);
        long cursor = eventos.cursoresConhecidos().getOrDefault(peer.instanciaId(), 0L);
        RequisicaoReconciliacao requisicao =
                new RequisicaoReconciliacao(Map.of(peer.instanciaId(), cursor));
        byte[] corpo = serializador.serializar(requisicao);
        SSLContext tls = criarContextoTls(
                new TrustManagerMalha(gerenciadorIdentidade, truststore, peer, false, auditoria));
        HttpClient cliente = criarClienteComContexto(tls);
        HttpRequest pedido = HttpRequest.newBuilder(uri(peer.host(), peer.porta(), "/malha/reconciliacao"))
                .timeout(PRAZO_REQUISICAO)
                .header("Content-Type", "application/json; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofByteArray(corpo))
                .build();
        HttpResponse<InputStream> resposta = enviar(cliente, pedido);
        try (InputStream respostaCorpo = resposta.body()) {
            validarCertificadoSessao(resposta.sslSession(), peer, false);
            exigirStatus(resposta.statusCode(), 200, "reconciliação");
            RespostaReconciliacao resultado =
                    serializador.desserializarRespostaReconciliacao(lerLimitado(respostaCorpo, LIMITE_CORPO));
            validarRespostaDoPeer(resultado, peer);
            if (resultado.ehSnapshot()) {
                eventos.aplicarSnapshot(resultado.snapshot());
                resultado.snapshot().eventos().forEach(this::notificar);
            } else {
                for (EnvelopeEvento evento : resultado.eventos()) {
                    if (eventos.registrarRecebido(evento)) {
                        notificar(evento);
                    }
                }
            }
            return resultado;
        }
    }

    @Override
    public void assinarEventos(PeerConfiavel peer, OuvinteEventosMalha callback) throws IOException {
        exigirIniciado();
        validarPeerConfiavel(peer);
        Objects.requireNonNull(callback, "ouvinte");
        SSLContext tls = criarContextoTls(
                new TrustManagerMalha(gerenciadorIdentidade, truststore, peer, false, auditoria));
        HttpClient cliente = criarClienteComContexto(tls);
        HttpRequest pedido = HttpRequest.newBuilder(uri(peer.host(), peer.porta(), "/malha/stream"))
                .timeout(PRAZO_REQUISICAO)
                .header("Accept", "text/event-stream")
                .GET()
                .build();
        HttpResponse<InputStream> resposta = enviar(cliente, pedido);
        validarCertificadoSessao(resposta.sslSession(), peer, false);
        if (resposta.statusCode() != 200
                || !resposta.headers().firstValue("Content-Type")
                        .orElse("").toLowerCase(java.util.Locale.ROOT).startsWith("text/event-stream")) {
            try (InputStream corpo = resposta.body()) {
                lerLimitado(corpo, LIMITE_CORPO);
            }
            throw new IOException("Peer rejeitou a assinatura SSE com HTTP " + resposta.statusCode());
        }

        Thread leitura = Thread.ofVirtual().name("kataphyge-sse-" + peer.instanciaId()).unstarted(() -> {
            try (InputStream corpo = resposta.body()) {
                streamsCliente.put(peer.instanciaId(), corpo);
                consumirSse(corpo, resposta.sslSession(), peer, callback);
            } catch (IOException e) {
                if (!fechado) {
                    LOG.log(System.Logger.Level.WARNING,
                            "Stream SSE mTLS encerrado para peer " + peer.instanciaId()
                                    + " (" + e.getClass().getSimpleName() + ")");
                }
            } finally {
                streamsCliente.remove(peer.instanciaId());
                threadsCliente.remove(peer.instanciaId(), Thread.currentThread());
            }
        });
        Thread anterior = threadsCliente.putIfAbsent(peer.instanciaId(), leitura);
        if (anterior != null) {
            resposta.body().close();
            throw new IOException("Já existe uma assinatura SSE para esse peer");
        }
        leitura.start();
    }

    @Override
    public synchronized void close() {
        if (fechado) {
            return;
        }
        fechado = true;
        streamsCliente.values().forEach(NoMalhaP2PHttps::fecharSilenciosamente);
        threadsCliente.values().forEach(Thread::interrupt);
        assinaturasServidor.forEach(AssinaturaSse::fechar);
        assinaturasServidor.clear();
        pararServidores();
        if (executor != null) {
            executor.shutdownNow();
        }
        temporizadores.shutdownNow();
        iniciado = false;
    }

    private HttpsServer criarServidor(int porta, SSLContext tls) throws IOException {
        String host = configuracao.hostEscuta();
        InetAddress endereco = "localhost".equalsIgnoreCase(host)
                ? InetAddress.getLoopbackAddress()
                : InetAddress.getByName(host.startsWith("[") && host.endsWith("]")
                        ? host.substring(1, host.length() - 1) : host);
        HttpsServer servidor = HttpsServer.create(new InetSocketAddress(endereco, porta), 0);
        servidor.setHttpsConfigurator(new HttpsConfigurator(tls) {
            @Override
            public void configure(HttpsParameters parametros) {
                SSLParameters ssl = tls.getDefaultSSLParameters();
                ssl.setProtocols(new String[] { "TLSv1.3", "TLSv1.2" });
                ssl.setNeedClientAuth(true);
                parametros.setSSLParameters(ssl);
                parametros.setNeedClientAuth(true);
            }
        });
        servidor.setExecutor(executor);
        if (porta == portaOperacional || porta == configuracao.porta()) {
            servidor.createContext("/malha/eventos", this::atenderEvento);
            servidor.createContext("/malha/reconciliacao", this::atenderReconciliacao);
            servidor.createContext("/malha/stream", this::atenderStream);
        } else {
            servidor.createContext("/malha/pareamento", this::atenderPareamento);
        }
        return servidor;
    }

    private SSLContext criarContextoTls(TrustManager trustManager) throws IOException {
        return criarContextoTls(contexto.keyManagers(), trustManager);
    }

    private SSLContext criarContextoTls( javax.net.ssl.KeyManager[] keyManagers, TrustManager trustManager)
            throws IOException {
        try {
            SSLContext tls = SSLContext.getInstance("TLS");
            tls.init(keyManagers, new TrustManager[] { trustManager }, new SecureRandom());
            return tls;
        } catch (GeneralSecurityException e) {
            throw new IOException("Não foi possível configurar TLS mTLS para a malha", e);
        }
    }

    private HttpClient criarCliente(TrustManager trustManager) throws IOException {
        return criarClienteComContexto(criarContextoTls(trustManager));
    }

    private HttpClient criarClienteComContexto(SSLContext tls) {
        SSLParameters parametros = tls.getDefaultSSLParameters();
        parametros.setProtocols(new String[] { "TLSv1.3", "TLSv1.2" });
        parametros.setEndpointIdentificationAlgorithm(null);
        return HttpClient.newBuilder()
                .sslContext(tls)
                .sslParameters(parametros)
                .connectTimeout(PRAZO_CONEXAO)
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1)
                .executor(executor)
                .build();
    }

    private HttpsExchange extrairPeerOperacional(HttpExchange exchange) throws IOException {
        if (!(exchange instanceof HttpsExchange https)) {
            throw new IOException("Endpoint da malha exige HTTPS");
        }
        IdentidadePublica identidade = identidadeSessao(Optional.of(https.getSSLSession()));
        if (!truststore.verificarCertificado(
                identidade.certificadoDer(), identidade.instanciaId(), identidade.papel())) {
            throw new IOException("Certificado do peer não está fixado ou foi revogado");
        }
        return https;
    }

    private void atenderPareamento(HttpExchange exchange) throws IOException {
        ScheduledFuture<?> timeout = agendarFechamento(exchange);
        try {
            if (!"GET".equals(exchange.getRequestMethod())
                    || !"/malha/pareamento".equals(exchange.getRequestURI().getPath())) {
                responder(exchange, 405, new byte[0], "application/json");
                return;
            }
            if (!(exchange instanceof HttpsExchange https)) {
                responder(exchange, 403, new byte[0], "application/json");
                return;
            }
            identidadeSessao(Optional.of(https.getSSLSession()));
            byte[] resposta = jsonIdentidade(contexto.identidade());
            responder(exchange, 200, resposta, "application/json; charset=utf-8");
        } catch (IOException e) {
            LOG.log(System.Logger.Level.WARNING, "Handshake de pareamento recusado");
            responderSeAberto(exchange, 403);
        } finally {
            timeout.cancel(false);
        }
    }

    private void atenderEvento(HttpExchange exchange) throws IOException {
        ScheduledFuture<?> timeout = agendarFechamento(exchange);
        try {
            if (!"POST".equals(exchange.getRequestMethod())
                    || !"/malha/eventos".equals(exchange.getRequestURI().getPath())) {
                responder(exchange, 405, new byte[0], "application/json");
                return;
            }
            HttpsExchange https;
            IdentidadePublica identidade;
            try {
                https = extrairPeerOperacional(exchange);
                identidade = identidadeSessao(Optional.of(https.getSSLSession()));
            } catch (IOException e) {
                responder(exchange, 403, new byte[0], "application/json");
                return;
            }
            EnvelopeEvento evento;
            try {
                validarContentType(exchange.getRequestHeaders());
                evento = serializador.desserializarEnvelope(lerLimitado(exchange.getRequestBody(), LIMITE_CORPO));
            } catch (IOException | IllegalArgumentException e) {
                responder(exchange, 400, new byte[0], "application/json");
                return;
            }
            String motivo = motivoAutorizacao(identidade, evento);
            if (motivo != null) {
                auditarNegacao(identidade, evento.tipoEvento().name(), motivo);
                responder(exchange, 403, new byte[0], "application/json");
                return;
            }
            try {
                boolean novo = eventos.registrarRecebido(evento);
                if (novo) {
                    notificar(evento);
                }
            } catch (IOException e) {
                responder(exchange, 409, new byte[0], "application/json");
                return;
            }
            responder(exchange, 204, new byte[0], "application/json");
        } catch (IOException e) {
            responderSeAberto(exchange, 500);
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.ERROR,
                    "Falha interna no endpoint de eventos (" + e.getClass().getSimpleName() + ")");
            responderSeAberto(exchange, 500);
        } finally {
            timeout.cancel(false);
        }
    }

    private void atenderReconciliacao(HttpExchange exchange) throws IOException {
        ScheduledFuture<?> timeout = agendarFechamento(exchange);
        try {
            if (!"POST".equals(exchange.getRequestMethod())
                    || !"/malha/reconciliacao".equals(exchange.getRequestURI().getPath())) {
                responder(exchange, 405, new byte[0], "application/json");
                return;
            }
            HttpsExchange https;
            IdentidadePublica identidade;
            try {
                https = extrairPeerOperacional(exchange);
                identidade = identidadeSessao(Optional.of(https.getSSLSession()));
            } catch (IOException e) {
                responder(exchange, 403, new byte[0], "application/json");
                return;
            }
            RequisicaoReconciliacao requisicao;
            try {
                validarContentType(exchange.getRequestHeaders());
                requisicao = serializador.desserializarRequisicao(
                        lerLimitado(exchange.getRequestBody(), LIMITE_CORPO));
            } catch (IOException | IllegalArgumentException e) {
                responder(exchange, 400, new byte[0], "application/json");
                return;
            }
            java.util.UUID origemLocal = contexto.identidade().instanciaId();
            if (requisicao.cursoresConhecidos().keySet().stream()
                    .anyMatch(origem -> !origem.equals(origemLocal))) {
                auditarNegacao(identidade, "RECONCILIACAO", "CURSOR_ORIGEM_DIVERGENTE");
                responder(exchange, 403, new byte[0], "application/json");
                return;
            }
            long cursor = requisicao.cursoresConhecidos()
                    .getOrDefault(origemLocal, 0L);
            RespostaReconciliacao resposta = eventos.gerarRespostaReconciliacao(
                    new RequisicaoReconciliacao(Map.of(origemLocal, cursor)), java.time.Instant.now());
            resposta = filtrarRespostaPorPeer(resposta, contexto.identidade());
            responder(exchange, 200, serializador.serializar(resposta),
                    "application/json; charset=utf-8");
        } catch (IOException e) {
            responderSeAberto(exchange, 500);
        } finally {
            timeout.cancel(false);
        }
    }

    private void atenderStream(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())
                || !"/malha/stream".equals(exchange.getRequestURI().getPath())) {
            responder(exchange, 405, new byte[0], "application/json");
            return;
        }
        HttpsExchange https;
        IdentidadePublica identidade;
        try {
            https = extrairPeerOperacional(exchange);
            identidade = identidadeSessao(Optional.of(https.getSSLSession()));
        } catch (IOException e) {
            responder(exchange, 403, new byte[0], "application/json");
            return;
        }
        if (!limiteStreams.tryAcquire()) {
            responder(exchange, 429, new byte[0], "application/json");
            return;
        }
        exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-cache, no-transform");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.sendResponseHeaders(200, 0);
        AssinaturaSse assinatura = new AssinaturaSse(
                exchange, https.getSSLSession());
        assinaturasServidor.add(assinatura);
        try {
            while (!fechado && !Thread.currentThread().isInterrupted()) {
                if (!truststore.verificarCertificado(identidade.certificadoDer(),
                        identidade.instanciaId(), identidade.papel())) {
                    break;
                }
                assinatura.enviar(": heartbeat\n\n".getBytes(StandardCharsets.UTF_8));
                Thread.sleep(5_000);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            LOG.log(System.Logger.Level.DEBUG, "Stream SSE encerrado para " + identidade.instanciaId());
        } finally {
            assinaturasServidor.remove(assinatura);
            assinatura.fechar();
            limiteStreams.release();
        }
    }

    private void transmitirLocalmente(EnvelopeEvento evento) {
        if (!evento.origemInstanciaId().equals(contexto.identidade().instanciaId())
                || evento.papelOrigem() != papelLocal) {
            return;
        }
        byte[] json;
        try {
            json = serializador.serializar(evento);
        } catch (IOException e) {
            LOG.log(System.Logger.Level.ERROR, "Não foi possível serializar evento local para SSE", e);
            return;
        }
        byte[] sse = ("id: " + evento.eventId() + "\ndata: "
                + new String(json, StandardCharsets.UTF_8) + "\n\n").getBytes(StandardCharsets.UTF_8);
        for (AssinaturaSse assinatura : assinaturasServidor) {
            try {
                IdentidadePublica peer = identidadeSessao(Optional.of(assinatura.sessao));
                if (truststore.verificarCertificado(peer.certificadoDer(),
                        peer.instanciaId(), peer.papel())) {
                    assinatura.enviar(sse);
                } else {
                    assinatura.fechar();
                    assinaturasServidor.remove(assinatura);
                }
            } catch (IOException e) {
                assinatura.fechar();
                assinaturasServidor.remove(assinatura);
            }
        }
    }

    private void consumirSse(
            InputStream corpo, Optional<SSLSession> sessao, PeerConfiavel peer,
            OuvinteEventosMalha callback) throws IOException {
        IdentidadePublica identidade = identidadeSessao(sessao);
        ByteArrayOutputStream dados = new ByteArrayOutputStream();
        while (!fechado) {
            if (!truststore.verificarCertificado(identidade.certificadoDer(),
                    identidade.instanciaId(), identidade.papel())) {
                throw new IOException("Peer SSE foi revogado");
            }
            String linha = lerLinhaUtf8(corpo, LIMITE_CORPO);
            if (linha == null) {
                return;
            }
            if (linha.isEmpty()) {
                if (dados.size() > 0) {
                    byte[] json = dados.toByteArray();
                    dados.reset();
                    EnvelopeEvento evento = serializador.desserializarEnvelope(json);
                    String motivo = motivoAutorizacao(identidade, evento);
                    if (motivo != null) {
                        auditarNegacao(identidade, evento.tipoEvento().name(), motivo);
                        throw new IOException("Evento SSE diverge da identidade TLS do peer");
                    }
                    eventos.registrarRecebido(evento);
                    callback.aoReceber(evento);
                }
            } else if (linha.startsWith(":")) {
                continue;
            } else if (linha.startsWith("data:")) {
                if (dados.size() > 0) {
                    throw new IOException("SSE com múltiplos campos data não é aceito");
                }
                byte[] valor = linha.substring(5).stripLeading().getBytes(StandardCharsets.UTF_8);
                if (valor.length > LIMITE_CORPO) {
                    throw new IOException("Evento SSE excede limite de tamanho");
                }
                dados.write(valor);
            } else if (!linha.startsWith("id:")) {
                throw new IOException("Campo SSE desconhecido");
            }
        }
    }

    private void validarRespostaDoPeer(RespostaReconciliacao resposta, PeerConfiavel peer)
            throws IOException {
        if (resposta.ehSnapshot()) {
            SnapshotEstado snapshot = resposta.snapshot();
            if (snapshot.cursores().keySet().stream()
                    .anyMatch(origem -> !origem.equals(peer.instanciaId()))) {
                auditarNegacao(peer, "RECONCILIACAO", "CURSOR_ORIGEM_DIVERGENTE");
                throw new IOException("Snapshot contém cursor divergente do certificado TLS");
            }
            for (EnvelopeEvento evento : snapshot.eventos()) {
                validarEventoResposta(peer, evento);
            }
        } else {
            for (EnvelopeEvento evento : resposta.eventos()) {
                validarEventoResposta(peer, evento);
            }
        }
    }

    private void validarEventoResposta(PeerConfiavel peer, EnvelopeEvento evento) throws IOException {
        if (!evento.origemInstanciaId().equals(peer.instanciaId())
                || evento.papelOrigem() != peer.papelEsperado()) {
            auditarNegacao(peer, evento.tipoEvento().name(), "IDENTIDADE_ENVELOPE_DIVERGENTE");
            throw new IOException("Evento de reconciliação diverge do certificado TLS");
        }
        if (!papelPodePublicar(peer.papelEsperado(), evento.tipoEvento())) {
            auditarNegacao(peer, evento.tipoEvento().name(), "TIPO_NAO_AUTORIZADO");
            throw new IOException("Peer enviou tipo de evento não autorizado");
        }
    }

    private RespostaReconciliacao filtrarRespostaPorPeer(
            RespostaReconciliacao resposta, IdentidadePublica identidade) {
        if (!resposta.ehSnapshot()) {
            return RespostaReconciliacao.delta(resposta.eventos().stream()
                    .filter(evento -> evento.origemInstanciaId().equals(identidade.instanciaId())
                            && evento.papelOrigem() == identidade.papel()
                            && papelPodePublicar(identidade.papel(), evento.tipoEvento()))
                    .toList());
        }
        SnapshotEstado snapshot = resposta.snapshot();
        long cursor = snapshot.cursores().getOrDefault(identidade.instanciaId(), 0L);
        SnapshotEstado filtrado = new SnapshotEstado(
                snapshot.geradoEm(),
                snapshot.eventos().stream()
                        .filter(evento -> evento.origemInstanciaId().equals(identidade.instanciaId())
                                && evento.papelOrigem() == identidade.papel()
                                && papelPodePublicar(identidade.papel(), evento.tipoEvento()))
                        .toList(),
                Map.of(identidade.instanciaId(), cursor));
        return RespostaReconciliacao.snapshot(filtrado);
    }

    private String motivoAutorizacao(IdentidadePublica identidade, EnvelopeEvento evento) {
        if (!evento.origemInstanciaId().equals(identidade.instanciaId())) {
            return "ORIGEM_DIVERGENTE";
        }
        if (evento.papelOrigem() != identidade.papel()) {
            return "PAPEL_DIVERGENTE";
        }
        if (!papelPodePublicar(identidade.papel(), evento.tipoEvento())) {
            return "TIPO_NAO_AUTORIZADO";
        }
        return null;
    }

    private static boolean papelPodePublicar(Papel papel, TipoEvento tipo) {
        return switch (papel) {
            case TSAPHAH -> tipo == TipoEvento.FLUXO_AGREGADO;
            case BINAH -> tipo == TipoEvento.RISCO_DETECTADO;
            case GADAR -> tipo == TipoEvento.SIMULACAO || tipo == TipoEvento.ESTADO_ACAO;
        };
    }

    private void auditarNegacao(IdentidadePublica identidade, String tipo, String motivo)
            throws IOException {
        registrarAuditoriaNegacao(identidade.instanciaId(), identidade.papel(), tipo, motivo);
    }

    private void auditarNegacao(PeerConfiavel peer, String tipo, String motivo) throws IOException {
        registrarAuditoriaNegacao(peer.instanciaId(), peer.papelEsperado(), tipo, motivo);
    }

    private void registrarAuditoriaNegacao(
            java.util.UUID instanciaId, Papel papel, String tipo, String motivo) throws IOException {
        auditoria.registrar("MALHA_AUTORIZACAO_NEGADA", Map.of(
                "peerInstanciaId", identificadorAuditoria(instanciaId),
                "papelCertificado", papel.name(),
                "tipoEvento", tipo,
                "motivo", motivo));
    }

    static String identificadorAuditoria(java.util.UUID instanciaId) {
        String hex = instanciaId.toString().replace("-", "");
        StringBuilder codificado = new StringBuilder(hex.length());
        for (int i = 0; i < hex.length(); i++) {
            char nibble = Character.toLowerCase(hex.charAt(i));
            codificado.append(nibble >= '0' && nibble <= '9'
                    ? (char) ('g' + nibble - '0')
                    : (char) ('a' + nibble - 'a'));
        }
        return codificado.toString();
    }

    private void validarPeerConfiavel(PeerConfiavel peer) throws IOException {
        Objects.requireNonNull(peer, "peer");
        boolean confiavel = truststore.listarPeersConfiaveis().stream().anyMatch(pareado ->
                pareado.instanciaId().equals(peer.instanciaId())
                        && pareado.papelEsperado() == peer.papelEsperado()
                        && pareado.host().equals(peer.host())
                        && pareado.porta() == peer.porta()
                        && pareado.fingerprintSha256().equals(peer.fingerprintSha256()));
        if (!confiavel) {
            throw new IOException("Peer não consta no truststore local");
        }
    }

    private IdentidadePublica identidadeSessao(Optional<SSLSession> sessao) throws IOException {
        if (sessao.isEmpty()) {
            throw new IOException("Sessão TLS ausente");
        }
        Certificate[] certificados;
        try {
            certificados = sessao.get().getPeerCertificates();
        } catch (javax.net.ssl.SSLPeerUnverifiedException e) {
            throw new IOException("Handshake mTLS não apresentou certificado de peer", e);
        }
        if (certificados.length != 1 || !(certificados[0] instanceof X509Certificate x509)) {
            throw new IOException("Handshake mTLS apresentou cadeia X.509 inesperada");
        }
        try {
            return gerenciadorIdentidade.validarCertificado(x509.getEncoded());
        } catch (java.security.cert.CertificateEncodingException e) {
            throw new IOException("Não foi possível extrair certificado do handshake TLS", e);
        }
    }

    private void validarCertificadoSessao(
            Optional<SSLSession> sessao, PeerConfiavel peer, boolean aceitarNovo) throws IOException {
        IdentidadePublica identidade = identidadeSessao(sessao);
        if (!aceitarNovo && (peer == null
                || !identidade.instanciaId().equals(peer.instanciaId())
                || identidade.papel() != peer.papelEsperado()
                || !truststore.verificarCertificado(identidade.certificadoDer(),
                        peer.instanciaId(), peer.papelEsperado()))) {
            throw new IOException("Certificado TLS divergente, não fixado ou revogado");
        }
    }

    private HttpResponse<InputStream> enviar(HttpClient cliente, HttpRequest pedido) throws IOException {
        try {
            return cliente.send(pedido, HttpResponse.BodyHandlers.ofInputStream());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Requisição mTLS interrompida", e);
        }
    }

    private byte[] lerLimitado(InputStream corpo, int limite) throws IOException {
        ScheduledFuture<?> timeout = temporizadores.schedule(
                () -> fecharSilenciosamente(corpo), PRAZO_REQUISICAO.toMillis(), TimeUnit.MILLISECONDS);
        try (InputStream entrada = corpo; ByteArrayOutputStream saida = new ByteArrayOutputStream()) {
            byte[] bloco = new byte[8192];
            int lidos;
            int total = 0;
            while ((lidos = entrada.read(bloco)) != -1) {
                total += lidos;
                if (total > limite) {
                    throw new IOException("Corpo excede o limite de " + limite + " bytes");
                }
                saida.write(bloco, 0, lidos);
            }
            return saida.toByteArray();
        } finally {
            timeout.cancel(false);
        }
    }

    private ScheduledFuture<?> agendarFechamento(HttpExchange exchange) {
        return temporizadores.schedule(exchange::close, PRAZO_REQUISICAO.toMillis(), TimeUnit.MILLISECONDS);
    }

    private static void validarContentType(Headers headers) throws IOException {
        String contentType = headers.getFirst("Content-Type");
        if (contentType == null || !contentType.toLowerCase(java.util.Locale.ROOT)
                .startsWith("application/json")) {
            throw new IOException("Content-Type deve ser application/json");
        }
    }

    private static byte[] jsonIdentidade(IdentidadePublica identidade) {
        String json = "{\"certificadoDer\":\""
                + Base64.getEncoder().encodeToString(identidade.certificadoDer())
                + "\",\"fingerprintSha256\":\"" + identidade.fingerprintSha256()
                + "\",\"instanciaId\":\"" + identidade.instanciaId()
                + "\",\"papel\":\"" + identidade.papel().name() + "\"}";
        return json.getBytes(StandardCharsets.UTF_8);
    }

    private IdentidadePublica lerIdentidadePareamento(byte[] jsonUtf8) throws IOException {
        String json;
        try {
            json = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(jsonUtf8))
                    .toString();
        } catch (CharacterCodingException e) {
            throw new IOException("Resposta de pareamento não é UTF-8", e);
        }
        Matcher matcher = JSON_PAREAMENTO.matcher(json);
        if (!matcher.matches()) {
            throw new IOException("Resposta de pareamento não está no formato canônico");
        }
        byte[] certificado;
        try {
            certificado = Base64.getDecoder().decode(matcher.group(1));
        } catch (IllegalArgumentException e) {
            throw new IOException("Certificado DER da resposta de pareamento inválido", e);
        }
        IdentidadePublica identidade = gerenciadorIdentidade.validarCertificado(certificado);
        if (!identidade.fingerprintSha256().equals(matcher.group(2))
                || !identidade.instanciaId().toString().equalsIgnoreCase(matcher.group(3))
                || !identidade.papel().name().equals(matcher.group(4))) {
            throw new IOException("Identidade declarada não corresponde ao certificado DER");
        }
        return identidade;
    }

    private static String lerLinhaUtf8(InputStream entrada, int limite) throws IOException {
        ByteArrayOutputStream linha = new ByteArrayOutputStream();
        int valor;
        while ((valor = entrada.read()) != -1) {
            if (valor == '\n') {
                byte[] bytes = linha.toByteArray();
                int tamanho = bytes.length;
                if (tamanho > 0 && bytes[tamanho - 1] == '\r') {
                    bytes = Arrays.copyOf(bytes, tamanho - 1);
                }
                try {
                    return StandardCharsets.UTF_8.newDecoder()
                            .onMalformedInput(CodingErrorAction.REPORT)
                            .onUnmappableCharacter(CodingErrorAction.REPORT)
                            .decode(ByteBuffer.wrap(bytes))
                            .toString();
                } catch (CharacterCodingException e) {
                    throw new IOException("Linha SSE não é UTF-8 válida", e);
                }
            }
            if (linha.size() >= limite) {
                throw new IOException("Linha SSE excede limite de tamanho");
            }
            linha.write(valor);
        }
        return linha.size() == 0 ? null : throwIncompleteLine();
    }

    private static String throwIncompleteLine() throws IOException {
        throw new IOException("Stream SSE terminou no meio de uma linha");
    }

    private void responder(
            HttpExchange exchange, int status, byte[] corpo, String contentType) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        if (status == 204 || corpo.length == 0) {
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
            return;
        }
        exchange.sendResponseHeaders(status, corpo.length);
        try (OutputStream saida = exchange.getResponseBody()) {
            saida.write(corpo);
        }
    }

    private void responderSeAberto(HttpExchange exchange, int status) {
        try {
            responder(exchange, status, new byte[0], "application/json");
        } catch (IOException e) {
            LOG.log(System.Logger.Level.DEBUG, "Não foi possível enviar resposta HTTP de erro");
        }
    }

    private static void exigirStatus(int obtido, int esperado, String operacao) throws IOException {
        if (obtido != esperado) {
            throw new IOException("Peer respondeu HTTP " + obtido + " durante " + operacao);
        }
    }

    private static URI uri(String host, int porta, String caminho) throws IOException {
        if (host == null || host.isBlank() || host.length() > 253
                || host.chars().anyMatch(Character::isISOControl)
                || porta < 1 || porta > 65_535) {
            throw new IOException("Endereço de peer inválido");
        }
        String hostUri = host.startsWith("[") && host.endsWith("]")
                ? host.substring(1, host.length() - 1) : host;
        try {
            return new URI("https", null, hostUri, porta, caminho, null, null);
        } catch (URISyntaxException e) {
            throw new IOException("Endereço HTTPS do peer inválido", e);
        }
    }

    private static int portaPareamento(int porta) throws IOException {
        if (porta < 1 || porta >= 65_535) {
            throw new IOException("Porta operacional inválida para listener de pareamento");
        }
        return porta + 1;
    }

    private void notificar(EnvelopeEvento evento) {
        try {
            ouvinte.aoReceber(evento);
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.ERROR,
                    "Ouvinte local falhou ao receber evento " + evento.eventId(), e);
        }
    }

    private void exigirIniciado() {
        if (!iniciado || fechado) {
            throw new IllegalStateException("Nó P2P não está iniciado");
        }
    }

    private void pararServidores() {
        if (servidorOperacional != null) {
            servidorOperacional.stop(0);
            servidorOperacional = null;
        }
        if (servidorPareamento != null) {
            servidorPareamento.stop(0);
            servidorPareamento = null;
        }
    }

    private static void fecharSilenciosamente(AutoCloseable recurso) {
        try {
            recurso.close();
        } catch (Exception e) {
            LOG.log(System.Logger.Level.DEBUG, "Falha ao fechar stream mTLS");
        }
    }

    private final class AssinaturaSse {
        private final HttpExchange exchange;
        private final SSLSession sessao;
        private final OutputStream saida;
        private volatile boolean fechada;

        AssinaturaSse(HttpExchange exchange, SSLSession sessao) throws IOException {
            this.exchange = exchange;
            this.sessao = sessao;
            saida = exchange.getResponseBody();
        }

        synchronized void enviar(byte[] bytes) throws IOException {
            if (fechada) {
                throw new IOException("Assinatura SSE encerrada");
            }
            saida.write(bytes);
            saida.flush();
        }

        synchronized void fechar() {
            if (fechada) {
                return;
            }
            fechada = true;
            fecharSilenciosamente(saida);
            exchange.close();
        }
    }
}
