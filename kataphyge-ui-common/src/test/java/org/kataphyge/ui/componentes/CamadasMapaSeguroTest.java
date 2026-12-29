package org.kataphyge.ui.componentes;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.kataphyge.core.api.NivelPrevisibilidade;
import org.kataphyge.core.api.PayloadFluxoAgregado;
import org.kataphyge.core.api.PayloadRiscoDetectado;
import org.kataphyge.core.api.PayloadSimulacao;
import org.kataphyge.core.api.TipoRisco;

class CamadasMapaSeguroTest {

    @Test
    void contratosDeCamadaRejeitamValoresForaDaFaixaETextoExecutavel() {
        Instant inicio = Instant.parse("2026-12-27T12:00:00Z");
        Instant fim = inicio.plusSeconds(60);
        assertThrows(IllegalArgumentException.class,
                () -> new PayloadFluxoAgregado(-23.5, -46.6, 99, inicio, fim, 5));
        assertThrows(IllegalArgumentException.class,
                () -> new PayloadFluxoAgregado(-23.5, -46.6, 100, inicio, fim, 4));
        assertThrows(IllegalArgumentException.class,
                () -> new PayloadFluxoAgregado(-23.5, -46.6, 100, inicio, inicio.plusSeconds(59), 5));
        assertThrows(IllegalArgumentException.class,
                () -> new PayloadRiscoDetectado(TipoRisco.ALAGAMENTO, NivelPrevisibilidade.ALTA,
                        91, -46.6, 500, inicio));
        assertThrows(IllegalArgumentException.class,
                () -> new PayloadSimulacao("<img src=x onerror=alert(1)>", "OK",
                        -23.5, -46.6, 500, inicio));
    }

    @Test
    void tooltipsUsamTextoEFluxosNaoExibemCoordenadas() throws IOException {
        try (InputStream recurso = getClass().getResourceAsStream("/mapa/poc.js")) {
            assertTrue(recurso != null);
            String script = new String(recurso.readAllBytes(), StandardCharsets.UTF_8);
            assertFalse(script.contains(".innerHTML"));
            assertTrue(script.contains("tooltipCampos[chave].textContent"));
            assertTrue(script.contains("contagem: String(fluxo.contagem)"));
            assertTrue(script.contains("celula: Math.round(fluxo.tamanhoCelula)"));
            assertTrue(script.contains("janela: fluxo.inicioJanela"));
        }
    }
}
