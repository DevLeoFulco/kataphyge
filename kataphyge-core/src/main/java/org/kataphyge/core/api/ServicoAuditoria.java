package org.kataphyge.core.api;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;

/** Auditoria persistente append-only, assinada pela identidade criptográfica da instância. */
public interface ServicoAuditoria extends AutoCloseable {

    void inicializar(
            Path arquivoBanco,
            Path arquivoKeystore,
            Papel papel,
            FonteSegredoKeystore fonteSegredo) throws IOException;

    RegistroAuditoria registrar(String categoria, Map<String, String> metadadosEstruturados)
            throws IOException;

    ResultadoVerificacaoAuditoria verificarIntegridade() throws IOException;

    List<RegistroAuditoria> listarRegistros(long depoisDeSeq, int limite) throws IOException;

    CheckpointAuditoria gerarCheckpoint() throws IOException;

    boolean verificarCheckpoint(CheckpointAuditoria checkpoint, byte[] certificadoDer)
            throws IOException;

    byte[] exportarCheckpointJson(CheckpointAuditoria checkpoint) throws IOException;

    CheckpointAuditoria importarCheckpointJson(byte[] jsonUtf8) throws IOException;

    @Override
    void close() throws IOException;

    static ServicoAuditoria abrir(
            Path arquivoBanco,
            Path arquivoKeystore,
            Papel papel,
            FonteSegredoKeystore fonteSegredo) throws IOException {
        ServicoAuditoria servico = ServiceLoader.load(ServicoAuditoria.class)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Serviço de auditoria indisponível"));
        servico.inicializar(arquivoBanco, arquivoKeystore, papel, fonteSegredo);
        return servico;
    }
}
