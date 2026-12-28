package org.kataphyge.ui.poc;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.kataphyge.core.api.NivelPrevisibilidade;
import org.kataphyge.core.api.TipoRisco;

final class RepositorioHistoricoEmMemoria implements RepositorioHistoricoRegional {

    private static final double RAIO_TERRA_METROS = 6_371_008.8;

    private final Map<String, EventoRegional> eventos = new LinkedHashMap<>();

    RepositorioHistoricoEmMemoria() {
        adicionarExemplo("exemplo-sp-encosta", "2025-08-14T12:30:00Z",
                "Encosta Norte — exemplo anonimizado",
                TipoRisco.DESLIZAMENTO, NivelPrevisibilidade.MEDIA,
                -23.5508, -46.6324, 420);
        adicionarExemplo("exemplo-sp-alagamento", "2025-01-23T09:15:00Z",
                "Eixo Central — exemplo anonimizado",
                TipoRisco.ALAGAMENTO, NivelPrevisibilidade.BAIXA,
                -23.5530, -46.6350, 600);
        adicionarExemplo("exemplo-recife-alagamento", "2025-04-02T16:45:00Z",
                "Zona Ribeirinha — exemplo anonimizado",
                TipoRisco.ALAGAMENTO, NivelPrevisibilidade.ALTA,
                -8.0520, -34.8810, 500);
        adicionarExemplo("exemplo-recife-encosta", "2024-11-19T11:20:00Z",
                "Setor de Encosta — exemplo anonimizado",
                TipoRisco.DESLIZAMENTO, NivelPrevisibilidade.BAIXA,
                -8.0470, -34.8760, 350);
    }

    @Override
    public synchronized void registrar(EventoRegional evento) {
        eventos.put(evento.id(), evento);
    }

    @Override
    public synchronized void remover(String id) {
        eventos.remove(id);
    }

    @Override
    public synchronized List<OcorrenciaRegional> buscar(
            double latitude, double longitude, double raioMetros, String excluirId) {
        List<OcorrenciaRegional> encontradas = new ArrayList<>();
        for (EventoRegional evento : eventos.values()) {
            if (evento.id().equals(excluirId)) {
                continue;
            }
            double distancia = distanciaMetros(latitude, longitude, evento.latitude(), evento.longitude());
            if (distancia <= raioMetros) {
                encontradas.add(new OcorrenciaRegional(evento, distancia));
            }
        }
        encontradas.sort(Comparator
                .comparing((OcorrenciaRegional ocorrencia) -> ocorrencia.evento().dataHora()).reversed()
                .thenComparingDouble(OcorrenciaRegional::distanciaMetros));
        return List.copyOf(encontradas);
    }

    private void adicionarExemplo(
            String id, String dataHora, String local, TipoRisco tipo, NivelPrevisibilidade previsibilidade,
            double latitude, double longitude, double raioMetros) {
        registrar(new EventoRegional(id, Instant.parse(dataHora), local, tipo, previsibilidade,
                latitude, longitude, raioMetros));
    }

    private static double distanciaMetros(double lat1, double lon1, double lat2, double lon2) {
        double deltaLat = Math.toRadians(lat2 - lat1);
        double deltaLon = Math.toRadians(lon2 - lon1);
        double senoLat = Math.sin(deltaLat / 2);
        double senoLon = Math.sin(deltaLon / 2);
        double a = senoLat * senoLat
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * senoLon * senoLon;
        double arco = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(Math.max(0, 1 - a)));
        return RAIO_TERRA_METROS * arco;
    }
}
