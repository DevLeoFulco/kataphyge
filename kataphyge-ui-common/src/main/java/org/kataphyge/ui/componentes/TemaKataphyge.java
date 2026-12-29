package org.kataphyge.ui.componentes;

import atlantafx.base.theme.PrimerDark;
import java.net.URL;
import java.util.Objects;
import javafx.application.Application;
import javafx.scene.Scene;
import javafx.stage.Stage;

/** Aplica o tema Kataphyge comum às janelas JavaFX. */
public final class TemaKataphyge {

    private static final String FOLHA_ESTILO = "/tema/kataphyge-dark.css";

    private TemaKataphyge() {
    }

    public static void aplicar(Scene cena) {
        Objects.requireNonNull(cena, "cena");
        Application.setUserAgentStylesheet(new PrimerDark().getUserAgentStylesheet());
        URL recurso = TemaKataphyge.class.getResource(FOLHA_ESTILO);
        if (recurso == null) {
            throw new IllegalStateException("Folha de estilo Kataphyge ausente: " + FOLHA_ESTILO);
        }
        String endereco = recurso.toExternalForm();
        if (!cena.getStylesheets().contains(endereco)) {
            cena.getStylesheets().add(endereco);
        }
    }

    public static void aplicar(Stage palco) {
        Objects.requireNonNull(palco, "palco");
        if (palco.getScene() == null) {
            throw new IllegalArgumentException("Stage precisa ter Scene antes da aplicação do tema");
        }
        aplicar(palco.getScene());
    }
}
