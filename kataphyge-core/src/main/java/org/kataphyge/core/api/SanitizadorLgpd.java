package org.kataphyge.core.api;

import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;

/** Agregação de fluxos e validação de campos externos antes da persistência/publicação. */
public interface SanitizadorLgpd {

    List<CelulaFluxoAgregada> agregarFluxos(
            List<ObservacaoFluxoBruta> observacoes, ParametrosAnonimizacao parametros);

    String sanitizarTexto(String texto);

    Map<String, String> sanitizarCampos(Map<String, String> campos, Set<String> camposPermitidos);

    static SanitizadorLgpd carregar() {
        return ServiceLoader.load(SanitizadorLgpd.class)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Sanitizador LGPD indisponível"));
    }
}
