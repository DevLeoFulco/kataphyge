package org.kataphyge.ui.poc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import org.kataphyge.core.api.NivelPrevisibilidade;
import org.kataphyge.core.api.TipoRisco;
import org.junit.jupiter.api.Test;

class RepositorioHistoricoEmMemoriaTest {

    private final RepositorioHistoricoEmMemoria repositorio = new RepositorioHistoricoEmMemoria();

    @Test
    void buscaExemplosDentroDoRaioGeodesicoEExcluiOEventoSelecionado() {
        List<RepositorioHistoricoRegional.OcorrenciaRegional> ocorrencias =
                repositorio.buscar(-23.5508, -46.6324, 800, null);

        assertEquals(2, ocorrencias.size());
        assertTrue(ocorrencias.stream().allMatch(ocorrencia -> ocorrencia.distanciaMetros() <= 800));

        List<RepositorioHistoricoRegional.OcorrenciaRegional> semEventoSelecionado =
                repositorio.buscar(-23.5508, -46.6324, 50, "exemplo-sp-encosta");
        assertTrue(semEventoSelecionado.isEmpty());
    }

    @Test
    void registraEAtualizaEventosDaSessaoPorIdentificador() {
        RepositorioHistoricoRegional.EventoRegional evento =
                new RepositorioHistoricoRegional.EventoRegional(
                        "sessao:9", Instant.parse("2026-01-01T00:00:00Z"), "Área de teste",
                        TipoRisco.DESLIZAMENTO, NivelPrevisibilidade.ALTA, -10, -40, 350);
        repositorio.registrar(evento);

        assertEquals(1, repositorio.buscar(-10, -40, 50, null).size());

        RepositorioHistoricoRegional.EventoRegional atualizado =
                new RepositorioHistoricoRegional.EventoRegional(
                        evento.id(), evento.dataHora(), evento.local(), evento.tipoRisco(),
                        evento.previsibilidade(), evento.latitude(), evento.longitude(), 900);
        repositorio.registrar(atualizado);

        assertEquals(1, repositorio.buscar(-10, -40, 50, null).size());
    }
}
