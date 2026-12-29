package org.kataphyge.ui.componentes.interno;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.kataphyge.core.api.NivelPrevisibilidade;
import org.kataphyge.core.api.TipoRisco;

class PonteJavaTest {

    @Test
    void validaCliqueJavaScriptAntesDeEncaminharAoAplicativo() {
        CliqueRecebido recebido = new CliqueRecebido();
        PonteJava ponte = new PonteJava(recebido);

        ponte.mapaClicado("91", "-46.6", "350", "2");
        ponte.mapaClicado("-23.5", "-46.6", "50001", "2");
        assertNull(recebido.latitude);

        ponte.mapaClicado("-23.5", "-46.6", "500", "2");
        assertEquals(-23.5, recebido.latitude);
        assertEquals(-46.6, recebido.longitude);
        assertEquals(500, recebido.raio);
        assertEquals("2", recebido.id);
    }

    @Test
    void encaminhaMarcadorSomenteComEnumsDoCatalogoCentral() {
        CliqueRecebido recebido = new CliqueRecebido();
        PonteJava ponte = new PonteJava(recebido);
        ponte.marcadorSelecionado("4", "Encosta", "DESLIZAMENTO", "CONFIRMADO",
                "500", "-23.5", "-46.6");
        assertEquals(TipoRisco.DESLIZAMENTO, recebido.tipoRisco);
        assertEquals(NivelPrevisibilidade.CONFIRMADO, recebido.previsibilidade);

        ponte.marcadorSelecionado("4", "Encosta", "RISK_INJECTED", "CONFIRMADO",
                "500", "-23.5", "-46.6");
        assertEquals(TipoRisco.DESLIZAMENTO, recebido.tipoRisco);
    }

    @Test
    void rejeitaEntradasDeRiscoMalformadasSemEncaminharDadosExternos() {
        CliqueRecebido recebido = new CliqueRecebido();
        PonteJava ponte = new PonteJava(recebido);

        ponte.riscoSelecionado("1;window.alert(1)");
        ponte.riscoSelecionado("-1");
        ponte.mapaClicado("NaN", "0", "350", "");
        ponte.mapaClicado("0", "181", "350", "");

        assertNull(recebido.riscoSelecionado);
        assertNull(recebido.latitude);
    }

    private static final class CliqueRecebido implements PonteJava.Ouvinte {
        private Double latitude;
        private double longitude;
        private double raio;
        private String id;
        private TipoRisco tipoRisco;
        private NivelPrevisibilidade previsibilidade;
        private Long riscoSelecionado;

        @Override
        public void webGl(boolean webgl, boolean webgl2, String renderer) { }

        @Override
        public void estado(String texto) { }

        @Override
        public void clique(double latitude, double longitude, double raioMetros, String idMarcador) {
            this.latitude = latitude;
            this.longitude = longitude;
            raio = raioMetros;
            id = idMarcador;
        }

        @Override
        public void cursor(double latitude, double longitude, double zoom) { }

        @Override
        public void errosJs(int quantidade) { }

        @Override
        public void marcadorSelecionado(long id, String local, TipoRisco tipoRisco,
                NivelPrevisibilidade previsibilidade,
                double raioMetros, double latitude, double longitude) {
            this.tipoRisco = tipoRisco;
            this.previsibilidade = previsibilidade;
        }

        @Override
        public void riscoSelecionado(long id) {
            riscoSelecionado = id;
        }
    }
}
