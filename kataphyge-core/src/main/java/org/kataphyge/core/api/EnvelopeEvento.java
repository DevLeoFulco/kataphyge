package org.kataphyge.core.api;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public record EnvelopeEvento(
        String schemaVersion,
        UUID eventId,
        UUID origemInstanciaId,
        Papel papelOrigem,
        TipoEvento tipoEvento,
        long sequenciaLocal,
        Instant ocorridoEm,
        Instant expiraEm,
        PayloadEvento payload) {

    private static final Pattern VERSAO = Pattern.compile("(\\d+)\\.(\\d+)");

    public EnvelopeEvento {
        Matcher versao = schemaVersion == null ? null : VERSAO.matcher(schemaVersion);
        if (versao == null || !versao.matches() || !"1".equals(versao.group(1))) {
            throw new IllegalArgumentException("schemaVersion deve usar MAJOR 1");
        }
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(origemInstanciaId, "origemInstanciaId");
        Objects.requireNonNull(papelOrigem, "papelOrigem");
        Objects.requireNonNull(tipoEvento, "tipoEvento");
        if (sequenciaLocal <= 0) {
            throw new IllegalArgumentException("sequenciaLocal deve ser positiva");
        }
        Objects.requireNonNull(ocorridoEm, "ocorridoEm");
        Objects.requireNonNull(expiraEm, "expiraEm");
        if (!expiraEm.isAfter(ocorridoEm)) {
            throw new IllegalArgumentException("expiraEm deve ser posterior a ocorridoEm");
        }
        Objects.requireNonNull(payload, "payload");
        boolean compativel = switch (tipoEvento) {
            case FLUXO_AGREGADO -> payload instanceof PayloadFluxoAgregado;
            case RISCO_DETECTADO -> payload instanceof PayloadRiscoDetectado;
            case SIMULACAO -> payload instanceof PayloadSimulacao;
            case ESTADO_ACAO -> payload instanceof PayloadEstadoAcao;
        };
        if (!compativel) {
            throw new IllegalArgumentException("tipoEvento incompatível com payload");
        }
    }
}
