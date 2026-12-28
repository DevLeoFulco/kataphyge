package org.kataphyge.core.lgpd;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.kataphyge.core.api.CelulaFluxoAgregada;
import org.kataphyge.core.api.ObservacaoFluxoBruta;
import org.kataphyge.core.api.ParametrosAnonimizacao;

class SanitizadorLgpdPadraoTest {

    private static final Instant AGORA = Instant.parse("2026-12-27T12:00:17Z");

    private final SanitizadorLgpdPadrao sanitizador = new SanitizadorLgpdPadrao();

    @Test
    void rejeitaCelulasJanelasELimiaresAbaixoDosMinimos() {
        assertThrows(IllegalArgumentException.class, () -> new ParametrosAnonimizacao(99.99, 60, 5));
        assertThrows(IllegalArgumentException.class, () -> new ParametrosAnonimizacao(100, 59, 5));
        assertThrows(IllegalArgumentException.class, () -> new ParametrosAnonimizacao(100, 60, 4));
        assertThrows(IllegalArgumentException.class, () -> new CelulaFluxoAgregada(
                0, 0, 99.99, AGORA, AGORA.plusSeconds(60), 5, 5));
        assertThrows(IllegalArgumentException.class, () -> new CelulaFluxoAgregada(
                0, 0, 100, AGORA, AGORA.plusSeconds(59), 5, 5));
        assertThrows(IllegalArgumentException.class, () -> new CelulaFluxoAgregada(
                0, 0, 100, AGORA, AGORA.plusSeconds(60), 4, 5));
    }

    @Test
    void suprimeCadaGrupoDeUmaAQuatroObservacoesEPublicaGrupoComK() {
        ParametrosAnonimizacao parametros = new ParametrosAnonimizacao(100, 60, 5);
        for (int quantidade = 1; quantidade < 5; quantidade++) {
            assertTrue(sanitizador.agregarFluxos(observacoes(quantidade, AGORA), parametros).isEmpty());
        }

        List<CelulaFluxoAgregada> resultado =
                sanitizador.agregarFluxos(observacoes(5, AGORA), parametros);
        assertEquals(1, resultado.size());
        assertEquals(5, resultado.get(0).contagem());
        assertEquals(5, resultado.get(0).limiarK());
        assertTrue(resultado.get(0).tamanhoCelulaMetros() >= 100);
        assertTrue(java.time.Duration.between(resultado.get(0).inicioJanela(),
                resultado.get(0).fimJanela()).getSeconds() >= 60);
    }

    @Test
    void suprimeGruposSeparadosPorJanelaERejeitaPiiCamposExtrasEControles() {
        ParametrosAnonimizacao parametros = new ParametrosAnonimizacao(100, 60, 5);
        ArrayList<ObservacaoFluxoBruta> divididas = new ArrayList<>();
        divididas.addAll(observacoes(3, AGORA));
        divididas.addAll(observacoes(3, AGORA.plusSeconds(60)));
        assertTrue(sanitizador.agregarFluxos(divididas, parametros).isEmpty());

        assertThrows(IllegalArgumentException.class, () -> sanitizador.sanitizarTexto("CPF 123.456.789-09"));
        assertThrows(IllegalArgumentException.class, () -> sanitizador.sanitizarTexto("contato a@exemplo.com"));
        assertThrows(IllegalArgumentException.class, () -> sanitizador.sanitizarTexto("ligue (11) 98765-4321"));
        assertThrows(IllegalArgumentException.class, () -> sanitizador.sanitizarTexto("texto\u0000inválido"));
        assertThrows(IllegalArgumentException.class, () -> sanitizador.sanitizarCampos(
                Map.of("descricao", "alerta", "nome", "pessoa"), Set.of("descricao")));
        assertEquals(Map.of("descricao", "alagamento"),
                sanitizador.sanitizarCampos(Map.of("descricao", "alagamento"), Set.of("descricao")));
    }

    private static List<ObservacaoFluxoBruta> observacoes(int quantidade, Instant instante) {
        ArrayList<ObservacaoFluxoBruta> resultado = new ArrayList<>();
        for (int i = 0; i < quantidade; i++) {
            resultado.add(new ObservacaoFluxoBruta(-23.55, -46.63, instante));
        }
        return resultado;
    }
}
