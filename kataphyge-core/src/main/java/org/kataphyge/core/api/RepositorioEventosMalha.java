package org.kataphyge.core.api;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.UUID;

/** Armazenamento local idempotente de eventos e estado de reconciliação. */
public interface RepositorioEventosMalha extends AutoCloseable {

    void inicializar(Path arquivoBanco) throws IOException;

    boolean registrarRecebido(EnvelopeEvento evento) throws IOException;

    EnvelopeEvento registrarProprio(
            UUID origemInstanciaId,
            Papel papel,
            TipoEvento tipo,
            Instant ocorridoEm,
            Instant expiraEm,
            PayloadEvento payload) throws IOException;

    List<EnvelopeEvento> consultarPorRaio(
            double latitude, double longitude, double raioMetros, Instant referenciaAgora)
            throws IOException;

    Map<UUID, Long> cursoresConhecidos() throws IOException;

    RespostaReconciliacao gerarRespostaReconciliacao(
            RequisicaoReconciliacao requisicao, Instant agora) throws IOException;

    void aplicarSnapshot(SnapshotEstado snapshot) throws IOException;

    @Override
    void close() throws IOException;

    static RepositorioEventosMalha abrir(Path arquivoBanco) throws IOException {
        RepositorioEventosMalha repositorio = ServiceLoader.load(RepositorioEventosMalha.class)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Repositório de eventos indisponível"));
        repositorio.inicializar(arquivoBanco);
        return repositorio;
    }
}
