package org.kataphyge.ui.poc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.kataphyge.core.api.NivelPrevisibilidade;
import org.kataphyge.core.api.TipoRisco;

class CatalogosDeRiscoTest {

    @Test
    void catalogoContemOsOnzeRiscosComRotulosEIdentificadoresUnicos() {
        assertEquals(11, TipoRisco.values().length);
        assertEquals("Acidente de trânsito", TipoRisco.ACIDENTE_TRANSITO.toString());
        assertEquals(TipoRisco.RISCO_QUIMICO,
                TipoRisco.porId(TipoRisco.RISCO_QUIMICO.id()).orElseThrow());
        assertEquals(11, java.util.Arrays.stream(TipoRisco.values())
                .map(TipoRisco::id).distinct().count());
    }

    @Test
    void previsibilidadeFornecePaletaExigidaParaMarcadoresELegenda() {
        assertEquals("#22c55e", NivelPrevisibilidade.BAIXA.cor());
        assertEquals("rgba(34, 197, 94, 0.22)", NivelPrevisibilidade.BAIXA.corPreenchimento());
        assertEquals("#eab308", NivelPrevisibilidade.MEDIA.cor());
        assertEquals("#ef4444", NivelPrevisibilidade.ALTA.cor());
        assertEquals("#111827", NivelPrevisibilidade.CONFIRMADO.cor());
        assertEquals("rgba(17, 24, 39, 0.34)", NivelPrevisibilidade.CONFIRMADO.corPreenchimento());
        assertEquals("#f8fafc", NivelPrevisibilidade.CONFIRMADO.corContorno());
        assertTrue(NivelPrevisibilidade.porId("DESCONHECIDO").isEmpty());
    }
}
