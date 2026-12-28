package org.kataphyge.ui.poc;

import org.kataphyge.core.api.NivelPrevisibilidade;
import org.kataphyge.core.api.TipoRisco;

/**
 * Objeto exposto ao JavaScript como {@code window.javaBridge}.
 *
 * <p>SEGURANÇA: o WebView expõe TODOS os métodos públicos deste objeto, inclusive os herdados
 * de Object (como getClass()). Por isso a ponte só é segura se a página carregada for 100%
 * nossa: conteúdo servido só pelo servidor local, CSP estrita e navegação travada no app.
 * Tudo o que chega do JS é entrada não confiável: é convertido, validado e limitado aqui.
 */
public final class PonteJava {

    /** Destino das mensagens da página (implementado pelo app, na thread do JavaFX). */
    interface Ouvinte {
        void webGl(boolean webgl, boolean webgl2, String renderer);

        void estado(String texto);

        void clique(double latitude, double longitude, double raioMetros, String idMarcador);

        void cursor(double latitude, double longitude, double zoom);

        void errosJs(int quantidade);

        void marcadorSelecionado(long id, String local, TipoRisco tipoRisco,
                NivelPrevisibilidade previsibilidade,
                double raioMetros, double latitude, double longitude);
    }

    private static final int LIMITE_DE_TEXTO = 300;

    private final Ouvinte ouvinte;

    PonteJava(Ouvinte ouvinte) {
        this.ouvinte = ouvinte;
    }

    public void relatarWebGl(String webgl, String webgl2, String renderer) {
        Boolean suporteWebgl = lerBooleano(webgl);
        Boolean suporteWebgl2 = lerBooleano(webgl2);
        if (suporteWebgl != null && suporteWebgl2 != null) {
            ouvinte.webGl(suporteWebgl, suporteWebgl2, limitar(renderer));
        }
    }

    public void relatarEstado(String texto) {
        ouvinte.estado(limitar(texto));
    }

    public void mapaClicado(String latitude, String longitude) {
        mapaClicado(latitude, longitude, "350", "");
    }

    public void mapaClicado(String latitude, String longitude, String raio, String idMarcador) {
        try {
            double lat = Double.parseDouble(limitarEntradaNumerica(latitude));
            double lng = Double.parseDouble(limitarEntradaNumerica(longitude));
            double distancia = Double.parseDouble(limitarEntradaNumerica(raio));
            String id = validarIdOpcional(idMarcador);
            if (coordenadasValidas(lat, lng) && Double.isFinite(distancia)
                    && distancia >= 50 && distancia <= 50_000) {
                ouvinte.clique(lat, lng, distancia, id);
            }
        } catch (NumberFormatException | NullPointerException e) {
            // Entrada inválida vinda do JS é simplesmente ignorada.
        }
    }

    public void cursorAtualizado(String latitude, String longitude, String zoom) {
        try {
            double lat = Double.parseDouble(limitarEntradaNumerica(latitude));
            double lng = Double.parseDouble(limitarEntradaNumerica(longitude));
            double z = Double.parseDouble(limitarEntradaNumerica(zoom));
            if (coordenadasValidas(lat, lng) && Double.isFinite(z) && z >= 0 && z <= 19) {
                ouvinte.cursor(lat, lng, z);
            }
        } catch (NumberFormatException | NullPointerException e) {
            // Entrada inválida vinda do JS é ignorada.
        }
    }

    public void relatarErrosJs(String quantidade) {
        try {
            int total = Integer.parseInt(limitarEntradaNumerica(quantidade));
            if (total >= 0 && total <= 100_000) {
                ouvinte.errosJs(total);
            }
        } catch (NumberFormatException | NullPointerException e) {
            // Entrada inválida vinda do JS é ignorada.
        }
    }

    public void marcadorSelecionado(String id, String local, String tipoRiscoId, String previsibilidadeId,
            String raio, String latitude, String longitude) {
        try {
            long marcadorId = Long.parseLong(limitarEntradaNumerica(id));
            double distancia = Double.parseDouble(limitarEntradaNumerica(raio));
            double lat = Double.parseDouble(limitarEntradaNumerica(latitude));
            double lng = Double.parseDouble(limitarEntradaNumerica(longitude));
            String descricao = validarLocal(local);
            TipoRisco tipoRisco = TipoRisco.porId(tipoRiscoId).orElse(null);
            NivelPrevisibilidade previsibilidade =
                    NivelPrevisibilidade.porId(previsibilidadeId).orElse(null);
            if (marcadorId > 0 && distancia >= 50 && distancia <= 50_000
                    && Double.isFinite(distancia) && coordenadasValidas(lat, lng)
                    && tipoRisco != null && previsibilidade != null) {
                ouvinte.marcadorSelecionado(
                        marcadorId, descricao, tipoRisco, previsibilidade, distancia, lat, lng);
            }
        } catch (NumberFormatException | NullPointerException e) {
            // Entrada inválida vinda do JS é simplesmente ignorada.
        }
    }

    private static boolean coordenadasValidas(double latitude, double longitude) {
        return Double.isFinite(latitude) && Double.isFinite(longitude)
                && Math.abs(latitude) <= 90 && Math.abs(longitude) <= 180;
    }

    private static Boolean lerBooleano(String valor) {
        if (valor == null || valor.length() > 5) {
            return null;
        }
        if ("true".equalsIgnoreCase(valor)) {
            return true;
        }
        if ("false".equalsIgnoreCase(valor)) {
            return false;
        }
        return null;
    }

    private static String limitarEntradaNumerica(String texto) {
        if (texto == null || texto.length() > 32) {
            throw new NumberFormatException("Entrada numérica inválida");
        }
        return texto;
    }

    private static String validarIdOpcional(String texto) {
        if (texto == null || texto.isEmpty()) {
            return null;
        }
        long id = Long.parseLong(limitarEntradaNumerica(texto));
        return id > 0 ? Long.toString(id) : null;
    }

    private static String validarLocal(String texto) {
        if (texto == null || texto.length() > 80) {
            throw new NumberFormatException("Local inválido");
        }
        String local = texto.strip();
        if (local.isEmpty()) {
            throw new NumberFormatException("Local vazio");
        }
        for (int i = 0; i < local.length(); i++) {
            if (Character.isISOControl(local.charAt(i))) {
                throw new NumberFormatException("Local contém caracteres de controle");
            }
        }
        return local;
    }

    private static String limitar(String texto) {
        if (texto == null) {
            return "";
        }
        String limpo = texto.strip();
        return limpo.length() > LIMITE_DE_TEXTO ? limpo.substring(0, LIMITE_DE_TEXTO) + "..." : limpo;
    }
}
