package org.kataphyge.core.persistencia;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import org.kataphyge.core.api.EnvelopeEvento;
import org.kataphyge.core.api.Papel;
import org.kataphyge.core.api.PayloadEvento;
import org.kataphyge.core.api.PayloadEstadoAcao;
import org.kataphyge.core.api.PayloadFluxoAgregado;
import org.kataphyge.core.api.PayloadRiscoDetectado;
import org.kataphyge.core.api.PayloadSimulacao;
import org.kataphyge.core.api.RepositorioEventosMalha;
import org.kataphyge.core.api.RequisicaoReconciliacao;
import org.kataphyge.core.api.RespostaReconciliacao;
import org.kataphyge.core.api.SerializadorEventos;
import org.kataphyge.core.api.SnapshotEstado;
import org.kataphyge.core.api.TipoEvento;
import org.kataphyge.core.seguranca.PermissoesArquivos;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.PrecisionModel;

/** H2 file store; expired rows are pruned on every data operation. */
public final class RepositorioEventosMalhaH2 implements RepositorioEventosMalha {

    private static final Duration RETENCAO_DELTA = Duration.ofDays(30);
    private static final double RAIO_TERRA_METROS = 6_371_008.8;
    private static final GeometryFactory GEOMETRIAS =
            new GeometryFactory(new PrecisionModel(), 4326);

    private final SerializadorEventos serializador;
    private Path arquivoBanco;

    public RepositorioEventosMalhaH2() {
        this(SerializadorEventos.carregar());
    }

    public RepositorioEventosMalhaH2(SerializadorEventos serializador) {
        this.serializador = Objects.requireNonNull(serializador, "serializador");
    }

    @Override
    public synchronized void inicializar(Path arquivo) throws IOException {
        arquivoBanco = PermissoesArquivos.prepararArquivo(arquivo);
        try (Connection conexao = conectar(); Statement comando = conexao.createStatement()) {
            comando.execute("""
                    CREATE TABLE IF NOT EXISTS eventos_malha (
                        event_id UUID PRIMARY KEY,
                        origem_instancia_id UUID NOT NULL,
                        papel_origem VARCHAR(16) NOT NULL,
                        tipo_evento VARCHAR(32) NOT NULL,
                        sequencia_local BIGINT NOT NULL,
                        schema_version VARCHAR(16) NOT NULL,
                        ocorrido_em TIMESTAMP(9) WITH TIME ZONE NOT NULL,
                        expira_em TIMESTAMP(9) WITH TIME ZONE NOT NULL,
                        geom GEOMETRY(GEOMETRY, 4326),
                        payload_json CLOB NOT NULL,
                        CONSTRAINT uq_evento_origem_seq UNIQUE (origem_instancia_id, sequencia_local)
                    )
                    """);
            comando.execute("""
                    CREATE TABLE IF NOT EXISTS cursores_reconciliacao (
                        origem_instancia_id UUID PRIMARY KEY,
                        ultima_sequencia BIGINT NOT NULL CHECK (ultima_sequencia >= 0)
                    )
                    """);
            comando.execute("""
                    CREATE TABLE IF NOT EXISTS sequencia_emissao (
                        origem_instancia_id UUID PRIMARY KEY,
                        ultima_sequencia BIGINT NOT NULL CHECK (ultima_sequencia >= 0)
                    )
                    """);
            comando.execute("""
                    CREATE INDEX IF NOT EXISTS idx_eventos_expiracao
                    ON eventos_malha(expira_em)
                    """);
            comando.execute("""
                    CREATE INDEX IF NOT EXISTS idx_eventos_origem_ocorrido
                    ON eventos_malha(origem_instancia_id, ocorrido_em)
                    """);
            comando.execute("CREATE SPATIAL INDEX IF NOT EXISTS idx_eventos_geom ON eventos_malha(geom)");
            protegerBanco();
        } catch (SQLException e) {
            arquivoBanco = null;
            throw new IOException("Não foi possível inicializar o banco espacial da malha", e);
        }
    }

    @Override
    public synchronized boolean registrarRecebido(EnvelopeEvento evento) throws IOException {
        Objects.requireNonNull(evento, "evento");
        Instant agora = Instant.now();
        validarNaoExpirado(evento, agora);
        byte[] payloadJson = serializador.serializarPayload(evento.payload());
        try (Connection conexao = conectar()) {
            conexao.setAutoCommit(false);
            try {
                limparExpirados(conexao, agora);
                EnvelopeEvento existente = buscarPorOrigemSequencia(
                        conexao, evento.origemInstanciaId(), evento.sequenciaLocal());
                if (existente != null) {
                    if (!existente.equals(evento)) {
                        throw new IOException("Sequência causal já registrada com conteúdo divergente");
                    }
                    conexao.commit();
                    return false;
                }
                EnvelopeEvento mesmoId = buscarPorEventId(conexao, evento.eventId());
                if (mesmoId != null) {
                    throw new IOException("eventId já registrado para outra sequência ou conteúdo");
                }
                long cursor = consultarCursor(conexao, evento.origemInstanciaId());
                if (evento.sequenciaLocal() != cursor + 1) {
                    throw new IOException("Ordem causal inválida: sequência esperada " + (cursor + 1));
                }
                inserirEvento(conexao, evento, payloadJson);
                atualizarCursor(conexao, evento.origemInstanciaId(), evento.sequenciaLocal());
                conexao.commit();
                protegerBanco();
                return true;
            } catch (IOException | SQLException | RuntimeException e) {
                rollback(conexao, e);
                if (e instanceof IOException io) {
                    throw io;
                }
                throw new IOException("Não foi possível registrar evento recebido", e);
            }
        } catch (SQLException e) {
            throw new IOException("Não foi possível registrar evento recebido", e);
        }
    }

    @Override
    public synchronized EnvelopeEvento registrarProprio(
            UUID origemInstanciaId,
            Papel papel,
            TipoEvento tipo,
            Instant ocorridoEm,
            Instant expiraEm,
            PayloadEvento payload) throws IOException {
        Objects.requireNonNull(origemInstanciaId, "origemInstanciaId");
        Objects.requireNonNull(papel, "papel");
        Objects.requireNonNull(tipo, "tipo");
        Objects.requireNonNull(ocorridoEm, "ocorridoEm");
        Objects.requireNonNull(expiraEm, "expiraEm");
        Objects.requireNonNull(payload, "payload");

        try (Connection conexao = conectar()) {
            conexao.setAutoCommit(false);
            try {
                Instant agora = Instant.now();
                limparExpirados(conexao, agora);
                long sequencia = Math.max(
                        consultarSequenciaEmissao(conexao, origemInstanciaId),
                        consultarCursor(conexao, origemInstanciaId)) + 1;
                EnvelopeEvento evento = new EnvelopeEvento(
                        "1.0", UUID.randomUUID(), origemInstanciaId, papel, tipo,
                        sequencia, ocorridoEm, expiraEm, payload);
                validarNaoExpirado(evento, agora);
                byte[] payloadJson = serializador.serializarPayload(evento.payload());
                inserirEvento(conexao, evento, payloadJson);
                atualizarCursor(conexao, origemInstanciaId, sequencia);
                atualizarSequenciaEmissao(conexao, origemInstanciaId, sequencia);
                conexao.commit();
                protegerBanco();
                return evento;
            } catch (IOException | SQLException | RuntimeException e) {
                rollback(conexao, e);
                if (e instanceof IOException io) {
                    throw io;
                }
                throw new IOException("Não foi possível registrar evento próprio", e);
            }
        } catch (SQLException e) {
            throw new IOException("Não foi possível registrar evento próprio", e);
        }
    }

    @Override
    public synchronized List<EnvelopeEvento> consultarPorRaio(
            double latitude, double longitude, double raioMetros, Instant referenciaAgora)
            throws IOException {
        validarConsultaEspacial(latitude, longitude, raioMetros, referenciaAgora);
        try (Connection conexao = conectar()) {
            limparExpirados(conexao, referenciaAgora);
            Map<UUID, EnvelopeEvento> encontrados = new HashMap<>();
            for (org.locationtech.jts.geom.Envelope envelope :
                    envelopesBusca(latitude, longitude, raioMetros)) {
                Geometry area = GEOMETRIAS.toGeometry(envelope);
                try (PreparedStatement consulta = conexao.prepareStatement("""
                        SELECT event_id, origem_instancia_id, papel_origem, tipo_evento,
                               sequencia_local, schema_version, ocorrido_em, expira_em, payload_json
                        FROM eventos_malha
                        WHERE geom && ? AND expira_em > ?
                        """)) {
                    consulta.setObject(1, area);
                    consulta.setObject(2, OffsetDateTime.ofInstant(referenciaAgora, ZoneOffset.UTC));
                    try (ResultSet linhas = consulta.executeQuery()) {
                        while (linhas.next()) {
                            EnvelopeEvento evento = lerEvento(linhas);
                            if (distanciaMetros(latitude, longitude, coordenadas(evento).latitude(),
                                    coordenadas(evento).longitude()) <= raioMetros) {
                                encontrados.put(evento.eventId(), evento);
                            }
                        }
                    }
                } catch (SQLException e) {
                    throw new IOException("Consulta espacial H2 falhou", e);
                }
            }
            ArrayList<EnvelopeEvento> ordenados = new ArrayList<>(encontrados.values());
            ordenados.sort(Comparator.comparing(EnvelopeEvento::ocorridoEm)
                    .thenComparing(evento -> evento.origemInstanciaId().toString())
                    .thenComparingLong(EnvelopeEvento::sequenciaLocal));
            protegerBanco();
            return List.copyOf(ordenados);
        } catch (SQLException e) {
            throw new IOException("Não foi possível consultar eventos por raio", e);
        }
    }

    @Override
    public synchronized Map<UUID, Long> cursoresConhecidos() throws IOException {
        try (Connection conexao = conectar()) {
            TreeMap<UUID, Long> cursores = new TreeMap<>(Comparator.comparing(UUID::toString));
            try (PreparedStatement consulta = conexao.prepareStatement("""
                    SELECT origem_instancia_id, ultima_sequencia
                    FROM cursores_reconciliacao ORDER BY origem_instancia_id
                    """);
                    ResultSet linhas = consulta.executeQuery()) {
                while (linhas.next()) {
                    cursores.put(linhas.getObject(1, UUID.class), linhas.getLong(2));
                }
            }
            return java.util.Collections.unmodifiableMap(cursores);
        } catch (SQLException e) {
            throw new IOException("Não foi possível consultar cursores de reconciliação", e);
        }
    }

    @Override
    public synchronized RespostaReconciliacao gerarRespostaReconciliacao(
            RequisicaoReconciliacao requisicao, Instant agora) throws IOException {
        Objects.requireNonNull(requisicao, "requisicao");
        Objects.requireNonNull(agora, "agora");
        try (Connection conexao = conectar()) {
            limparExpirados(conexao, agora);
            Map<UUID, Long> cursores = cursoresConhecidos(conexao);
            Instant limiteRetencao = agora.minus(RETENCAO_DELTA);
            boolean lacuna = false;
            for (Map.Entry<UUID, Long> cursor : cursores.entrySet()) {
                long conhecidoRemoto = requisicao.cursoresConhecidos().getOrDefault(cursor.getKey(), 0L);
                if (cursor.getValue() <= conhecidoRemoto) {
                    continue;
                }
                Long menorDisponivel = menorSequenciaRetida(
                        conexao, cursor.getKey(), conhecidoRemoto, agora, limiteRetencao);
                if (menorDisponivel == null || menorDisponivel > conhecidoRemoto + 1) {
                    lacuna = true;
                    break;
                }
            }
            if (lacuna) {
                List<EnvelopeEvento> ativos = listarAtivos(conexao, agora);
                return RespostaReconciliacao.snapshot(new SnapshotEstado(agora, ativos, cursores));
            }

            ArrayList<EnvelopeEvento> delta = new ArrayList<>();
            for (Map.Entry<UUID, Long> cursor : cursores.entrySet()) {
                long conhecidoRemoto = requisicao.cursoresConhecidos().getOrDefault(cursor.getKey(), 0L);
                if (cursor.getValue() <= conhecidoRemoto) {
                    continue;
                }
                delta.addAll(listarDelta(conexao, cursor.getKey(), conhecidoRemoto, agora, limiteRetencao));
            }
            delta.sort(Comparator.comparing((EnvelopeEvento evento) -> evento.origemInstanciaId().toString())
                    .thenComparingLong(EnvelopeEvento::sequenciaLocal));
            return RespostaReconciliacao.delta(delta);
        } catch (SQLException e) {
            throw new IOException("Não foi possível gerar resposta de reconciliação", e);
        }
    }

    @Override
    public synchronized void aplicarSnapshot(SnapshotEstado snapshot) throws IOException {
        Objects.requireNonNull(snapshot, "snapshot");
        Instant agora = Instant.now();
        try (Connection conexao = conectar()) {
            conexao.setAutoCommit(false);
            try {
                limparExpirados(conexao, agora);
                for (Map.Entry<UUID, Long> cursor : snapshot.cursores().entrySet()) {
                    if (ehOrigemPropria(conexao, cursor.getKey())) {
                        continue;
                    }
                    long cursorAtual = consultarCursor(conexao, cursor.getKey());
                    if (cursor.getValue() < cursorAtual) {
                        throw new IOException("Snapshot não pode regredir o cursor causal");
                    }
                    try (PreparedStatement remover = conexao.prepareStatement(
                            "DELETE FROM eventos_malha WHERE origem_instancia_id = ?")) {
                        remover.setObject(1, cursor.getKey());
                        remover.executeUpdate();
                    }
                    try (PreparedStatement remover = conexao.prepareStatement(
                            "DELETE FROM cursores_reconciliacao WHERE origem_instancia_id = ?")) {
                        remover.setObject(1, cursor.getKey());
                        remover.executeUpdate();
                    }
                    atualizarCursor(conexao, cursor.getKey(), cursor.getValue());
                }
                for (EnvelopeEvento evento : snapshot.eventos()) {
                    if (ehOrigemPropria(conexao, evento.origemInstanciaId())) {
                        continue;
                    }
                    Long cursor = snapshot.cursores().get(evento.origemInstanciaId());
                    if (cursor == null || evento.sequenciaLocal() > cursor) {
                        throw new IOException("Snapshot contém evento sem cursor compatível");
                    }
                    if (evento.expiraEm().isAfter(agora)) {
                        inserirEvento(conexao, evento, serializador.serializarPayload(evento.payload()));
                    }
                }
                conexao.commit();
                protegerBanco();
            } catch (IOException | SQLException | RuntimeException e) {
                rollback(conexao, e);
                if (e instanceof IOException io) {
                    throw io;
                }
                throw new IOException("Não foi possível aplicar snapshot transacionalmente", e);
            }
        } catch (SQLException e) {
            throw new IOException("Não foi possível aplicar snapshot transacionalmente", e);
        }
    }

    @Override
    public void close() {
    }

    private void inserirEvento(Connection conexao, EnvelopeEvento evento, byte[] payloadJson)
            throws SQLException {
        try (PreparedStatement inserir = conexao.prepareStatement("""
                INSERT INTO eventos_malha
                (event_id, origem_instancia_id, papel_origem, tipo_evento, sequencia_local,
                 schema_version, ocorrido_em, expira_em, geom, payload_json)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """)) {
            inserir.setObject(1, evento.eventId());
            inserir.setObject(2, evento.origemInstanciaId());
            inserir.setString(3, evento.papelOrigem().name());
            inserir.setString(4, evento.tipoEvento().name());
            inserir.setLong(5, evento.sequenciaLocal());
            inserir.setString(6, evento.schemaVersion());
            inserir.setObject(7, OffsetDateTime.ofInstant(evento.ocorridoEm(), ZoneOffset.UTC));
            inserir.setObject(8, OffsetDateTime.ofInstant(evento.expiraEm(), ZoneOffset.UTC));
            Geometry ponto = geometriaEvento(evento.payload());
            if (ponto == null) {
                inserir.setNull(9, Types.OTHER);
            } else {
                inserir.setObject(9, ponto);
            }
            inserir.setString(10, new String(payloadJson, java.nio.charset.StandardCharsets.UTF_8));
            inserir.executeUpdate();
        }
    }

    private EnvelopeEvento lerEvento(ResultSet linha) throws SQLException, IOException {
        TipoEvento tipo = TipoEvento.valueOf(linha.getString("tipo_evento"));
        byte[] json = linha.getString("payload_json").getBytes(java.nio.charset.StandardCharsets.UTF_8);
        PayloadEvento payload = serializador.desserializarPayload(json, tipo);
        return new EnvelopeEvento(
                linha.getString("schema_version"),
                linha.getObject("event_id", UUID.class),
                linha.getObject("origem_instancia_id", UUID.class),
                Papel.valueOf(linha.getString("papel_origem")),
                tipo,
                linha.getLong("sequencia_local"),
                instante(linha, "ocorrido_em"),
                instante(linha, "expira_em"),
                payload);
    }

    private EnvelopeEvento buscarPorOrigemSequencia(Connection conexao, UUID origem, long sequencia)
            throws SQLException, IOException {
        try (PreparedStatement consulta = conexao.prepareStatement("""
                SELECT event_id, origem_instancia_id, papel_origem, tipo_evento,
                       sequencia_local, schema_version, ocorrido_em, expira_em, payload_json
                FROM eventos_malha WHERE origem_instancia_id = ? AND sequencia_local = ?
                """)) {
            consulta.setObject(1, origem);
            consulta.setLong(2, sequencia);
            try (ResultSet linha = consulta.executeQuery()) {
                return linha.next() ? lerEvento(linha) : null;
            }
        }
    }

    private EnvelopeEvento buscarPorEventId(Connection conexao, UUID eventId)
            throws SQLException, IOException {
        try (PreparedStatement consulta = conexao.prepareStatement("""
                SELECT event_id, origem_instancia_id, papel_origem, tipo_evento,
                       sequencia_local, schema_version, ocorrido_em, expira_em, payload_json
                FROM eventos_malha WHERE event_id = ?
                """)) {
            consulta.setObject(1, eventId);
            try (ResultSet linha = consulta.executeQuery()) {
                return linha.next() ? lerEvento(linha) : null;
            }
        }
    }

    private List<EnvelopeEvento> listarAtivos(Connection conexao, Instant agora)
            throws SQLException, IOException {
        try (PreparedStatement consulta = conexao.prepareStatement("""
                SELECT event_id, origem_instancia_id, papel_origem, tipo_evento,
                       sequencia_local, schema_version, ocorrido_em, expira_em, payload_json
                FROM eventos_malha WHERE expira_em > ?
                """)) {
            consulta.setObject(1, OffsetDateTime.ofInstant(agora, ZoneOffset.UTC));
            try (ResultSet linhas = consulta.executeQuery()) {
                ArrayList<EnvelopeEvento> eventos = new ArrayList<>();
                while (linhas.next()) {
                    eventos.add(lerEvento(linhas));
                }
                eventos.sort(Comparator.comparing((EnvelopeEvento evento) ->
                                evento.origemInstanciaId().toString())
                        .thenComparingLong(EnvelopeEvento::sequenciaLocal));
                return List.copyOf(eventos);
            }
        }
    }

    private List<EnvelopeEvento> listarDelta(
            Connection conexao, UUID origem, long cursor, Instant agora, Instant limiteRetencao)
            throws SQLException, IOException {
        try (PreparedStatement consulta = conexao.prepareStatement("""
                SELECT event_id, origem_instancia_id, papel_origem, tipo_evento,
                       sequencia_local, schema_version, ocorrido_em, expira_em, payload_json
                FROM eventos_malha
                WHERE origem_instancia_id = ? AND sequencia_local > ?
                  AND expira_em > ? AND ocorrido_em >= ?
                ORDER BY sequencia_local
                """)) {
            consulta.setObject(1, origem);
            consulta.setLong(2, cursor);
            consulta.setObject(3, OffsetDateTime.ofInstant(agora, ZoneOffset.UTC));
            consulta.setObject(4, OffsetDateTime.ofInstant(limiteRetencao, ZoneOffset.UTC));
            try (ResultSet linhas = consulta.executeQuery()) {
                ArrayList<EnvelopeEvento> eventos = new ArrayList<>();
                while (linhas.next()) {
                    eventos.add(lerEvento(linhas));
                }
                return eventos;
            }
        }
    }

    private static Long menorSequenciaRetida(
            Connection conexao, UUID origem, long cursor, Instant agora, Instant limiteRetencao)
            throws SQLException {
        try (PreparedStatement consulta = conexao.prepareStatement("""
                SELECT MIN(sequencia_local) FROM eventos_malha
                WHERE origem_instancia_id = ? AND sequencia_local > ?
                  AND expira_em > ? AND ocorrido_em >= ?
                """)) {
            consulta.setObject(1, origem);
            consulta.setLong(2, cursor);
            consulta.setObject(3, OffsetDateTime.ofInstant(agora, ZoneOffset.UTC));
            consulta.setObject(4, OffsetDateTime.ofInstant(limiteRetencao, ZoneOffset.UTC));
            try (ResultSet linha = consulta.executeQuery()) {
                if (!linha.next()) {
                    return null;
                }
                long valor = linha.getLong(1);
                return linha.wasNull() ? null : valor;
            }
        }
    }

    private static Map<UUID, Long> cursoresConhecidos(Connection conexao) throws SQLException {
        TreeMap<UUID, Long> cursores = new TreeMap<>(Comparator.comparing(UUID::toString));
        try (PreparedStatement consulta = conexao.prepareStatement("""
                SELECT origem_instancia_id, ultima_sequencia
                FROM cursores_reconciliacao ORDER BY origem_instancia_id
                """);
                ResultSet linhas = consulta.executeQuery()) {
            while (linhas.next()) {
                cursores.put(linhas.getObject(1, UUID.class), linhas.getLong(2));
            }
        }
        return java.util.Collections.unmodifiableMap(cursores);
    }

    private static long consultarCursor(Connection conexao, UUID origem) throws SQLException {
        try (PreparedStatement consulta = conexao.prepareStatement(
                "SELECT ultima_sequencia FROM cursores_reconciliacao WHERE origem_instancia_id = ?")) {
            consulta.setObject(1, origem);
            try (ResultSet linha = consulta.executeQuery()) {
                return linha.next() ? linha.getLong(1) : 0;
            }
        }
    }

    private static long consultarSequenciaEmissao(Connection conexao, UUID origem) throws SQLException {
        try (PreparedStatement consulta = conexao.prepareStatement("""
                SELECT ultima_sequencia FROM sequencia_emissao
                WHERE origem_instancia_id = ? FOR UPDATE
                """)) {
            consulta.setObject(1, origem);
            try (ResultSet linha = consulta.executeQuery()) {
                return linha.next() ? linha.getLong(1) : 0;
            }
        }
    }

    private static void atualizarCursor(Connection conexao, UUID origem, long sequencia)
            throws SQLException {
        try (PreparedStatement atualizar = conexao.prepareStatement("""
                MERGE INTO cursores_reconciliacao (origem_instancia_id, ultima_sequencia)
                KEY (origem_instancia_id) VALUES (?, ?)
                """)) {
            atualizar.setObject(1, origem);
            atualizar.setLong(2, sequencia);
            atualizar.executeUpdate();
        }
    }

    private static void atualizarSequenciaEmissao(Connection conexao, UUID origem, long sequencia)
            throws SQLException {
        try (PreparedStatement atualizar = conexao.prepareStatement("""
                MERGE INTO sequencia_emissao (origem_instancia_id, ultima_sequencia)
                KEY (origem_instancia_id) VALUES (?, ?)
                """)) {
            atualizar.setObject(1, origem);
            atualizar.setLong(2, sequencia);
            atualizar.executeUpdate();
        }
    }

    private static boolean ehOrigemPropria(Connection conexao, UUID origem) throws SQLException {
        try (PreparedStatement consulta = conexao.prepareStatement(
                "SELECT 1 FROM sequencia_emissao WHERE origem_instancia_id = ?")) {
            consulta.setObject(1, origem);
            try (ResultSet linha = consulta.executeQuery()) {
                return linha.next();
            }
        }
    }

    private static void limparExpirados(Connection conexao, Instant agora) throws SQLException {
        try (PreparedStatement remover = conexao.prepareStatement(
                "DELETE FROM eventos_malha WHERE expira_em <= ?")) {
            remover.setObject(1, OffsetDateTime.ofInstant(agora, ZoneOffset.UTC));
            remover.executeUpdate();
        }
    }

    private static void validarNaoExpirado(EnvelopeEvento evento, Instant agora) throws IOException {
        if (!evento.expiraEm().isAfter(agora)) {
            throw new IOException("Evento expirado não pode ser persistido ou reconciliado");
        }
    }

    private static void validarConsultaEspacial(
            double latitude, double longitude, double raio, Instant agora) {
        if (!Double.isFinite(latitude) || latitude < -90 || latitude > 90
                || !Double.isFinite(longitude) || longitude < -180 || longitude > 180
                || !Double.isFinite(raio) || raio <= 0 || agora == null) {
            throw new IllegalArgumentException("Centro, raio e instante da consulta devem ser válidos");
        }
    }

    private static List<org.locationtech.jts.geom.Envelope> envelopesBusca(
            double latitude, double longitude, double raio) {
        if (raio >= Math.PI * RAIO_TERRA_METROS) {
            return List.of(new org.locationtech.jts.geom.Envelope(-180, 180, -90, 90));
        }
        double deltaLatitude = Math.toDegrees(raio / RAIO_TERRA_METROS);
        double minLatitude = Math.max(-90, latitude - deltaLatitude);
        double maxLatitude = Math.min(90, latitude + deltaLatitude);
        if (minLatitude <= -90 || maxLatitude >= 90) {
            return List.of(new org.locationtech.jts.geom.Envelope(-180, 180, minLatitude, maxLatitude));
        }
        double cosLatitude = Math.cos(Math.toRadians(latitude));
        double deltaLongitude = Math.min(180, Math.toDegrees(
                raio / (RAIO_TERRA_METROS * cosLatitude)));
        double minLongitude = longitude - deltaLongitude;
        double maxLongitude = longitude + deltaLongitude;
        if (minLongitude < -180) {
            return List.of(
                    new org.locationtech.jts.geom.Envelope(-180, maxLongitude, minLatitude, maxLatitude),
                    new org.locationtech.jts.geom.Envelope(
                            minLongitude + 360, 180, minLatitude, maxLatitude));
        }
        if (maxLongitude > 180) {
            return List.of(
                    new org.locationtech.jts.geom.Envelope(minLongitude, 180, minLatitude, maxLatitude),
                    new org.locationtech.jts.geom.Envelope(
                            -180, maxLongitude - 360, minLatitude, maxLatitude));
        }
        return List.of(new org.locationtech.jts.geom.Envelope(
                minLongitude, maxLongitude, minLatitude, maxLatitude));
    }

    private static double distanciaMetros(double lat1, double lon1, double lat2, double lon2) {
        double deltaLat = Math.toRadians(lat2 - lat1);
        double deltaLon = Math.toRadians(lon2 - lon1);
        double senoLat = Math.sin(deltaLat / 2);
        double senoLon = Math.sin(deltaLon / 2);
        double a = senoLat * senoLat + Math.cos(Math.toRadians(lat1))
                * Math.cos(Math.toRadians(lat2)) * senoLon * senoLon;
        return 2 * RAIO_TERRA_METROS * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    private static Coordenadas coordenadas(EnvelopeEvento evento) throws IOException {
        PayloadEvento payload = evento.payload();
        if (payload instanceof PayloadFluxoAgregado fluxo) {
            return new Coordenadas(fluxo.latitude(), fluxo.longitude());
        }
        if (payload instanceof PayloadRiscoDetectado risco) {
            return new Coordenadas(risco.latitude(), risco.longitude());
        }
        if (payload instanceof PayloadSimulacao simulacao) {
            return new Coordenadas(simulacao.latitude(), simulacao.longitude());
        }
        throw new IOException("Evento sem geometria foi retornado pela busca espacial");
    }

    private static Geometry geometriaEvento(PayloadEvento payload) {
        if (payload instanceof PayloadFluxoAgregado fluxo) {
            return ponto(fluxo.longitude(), fluxo.latitude());
        }
        if (payload instanceof PayloadRiscoDetectado risco) {
            return ponto(risco.longitude(), risco.latitude());
        }
        if (payload instanceof PayloadSimulacao simulacao) {
            return ponto(simulacao.longitude(), simulacao.latitude());
        }
        if (payload instanceof PayloadEstadoAcao) {
            return null;
        }
        throw new IllegalArgumentException("Tipo de payload sem suporte espacial");
    }

    private static Geometry ponto(double longitude, double latitude) {
        Geometry ponto = GEOMETRIAS.createPoint(new org.locationtech.jts.geom.Coordinate(longitude, latitude));
        ponto.setSRID(4326);
        return ponto;
    }

    private Connection conectar() throws SQLException, IOException {
        if (arquivoBanco == null) {
            throw new IOException("Repositório de eventos ainda não foi inicializado");
        }
        String caminho = arquivoBanco.toString();
        if (caminho.indexOf(';') >= 0) {
            throw new IOException("Caminho do banco contém caractere de controle JDBC");
        }
        return DriverManager.getConnection("jdbc:h2:file:" + caminho + ";DB_CLOSE_ON_EXIT=FALSE");
    }

    private void protegerBanco() throws IOException {
        PermissoesArquivos.protegerArquivo(
                arquivoBanco.resolveSibling(arquivoBanco.getFileName() + ".mv.db"));
    }

    private static Instant instante(ResultSet linha, String coluna) throws SQLException {
        return linha.getObject(coluna, OffsetDateTime.class).toInstant();
    }

    private static void rollback(Connection conexao, Exception falha) {
        try {
            conexao.rollback();
        } catch (SQLException rollback) {
            falha.addSuppressed(rollback);
        }
    }

    private record Coordenadas(double latitude, double longitude) { }

}
