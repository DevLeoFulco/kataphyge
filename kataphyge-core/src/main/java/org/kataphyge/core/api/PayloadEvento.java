package org.kataphyge.core.api;

/** Marcador fechado para payloads versionados e sem campos de identificação pessoal. */
public sealed interface PayloadEvento permits
        PayloadFluxoAgregado, PayloadRiscoDetectado, PayloadSimulacao, PayloadEstadoAcao {
}
