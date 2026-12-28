package org.kataphyge.ui.poc;

import java.time.Instant;
import java.util.List;
import org.kataphyge.core.api.NivelPrevisibilidade;
import org.kataphyge.core.api.TipoRisco;

/** Contrato substituível para consultas regionais; a implementação atual é apenas de sessão. */
public interface RepositorioHistoricoRegional {

    void registrar(EventoRegional evento);

    void remover(String id);

    List<OcorrenciaRegional> buscar(double latitude, double longitude, double raioMetros, String excluirId);

    record EventoRegional(
            String id,
            Instant dataHora,
            String local,
            TipoRisco tipoRisco,
            NivelPrevisibilidade previsibilidade,
            double latitude,
            double longitude,
            double raioMetros) {
    }

    record OcorrenciaRegional(EventoRegional evento, double distanciaMetros) {
    }
}
