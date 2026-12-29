package org.kataphyge.ui.componentes;

import java.util.Arrays;
import java.util.Optional;
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.layout.GridPane;
import javafx.stage.Modality;
import javafx.stage.Window;
import org.kataphyge.core.api.FonteSegredoKeystore;

/** Solicita e mantém temporariamente a senha do keystore em um buffer mutável. */
public final class DialogoSenhaKeystore implements FonteSegredoKeystore, AutoCloseable {

    private static final int COMPRIMENTO_MINIMO = 12;

    private final PasswordField senha = new PasswordField();
    private final PasswordField confirmacao = new PasswordField();
    private char[] segredo;
    private boolean fechado;

    private DialogoSenhaKeystore() {
    }

    public static Optional<DialogoSenhaKeystore> solicitar(Window proprietaria, boolean criarKeystore) {
        DialogoSenhaKeystore fonte = new DialogoSenhaKeystore();
        Dialog<ButtonType> dialogo = new Dialog<>();
        dialogo.setTitle(criarKeystore ? "Criar identidade Kataphyge" : "Desbloquear identidade Kataphyge");
        dialogo.setHeaderText(criarKeystore
                ? "Defina a senha de proteção do keystore PKCS#12."
                : "Informe a senha do keystore PKCS#12.");
        dialogo.initModality(Modality.APPLICATION_MODAL);
        if (proprietaria != null) {
            dialogo.initOwner(proprietaria);
        }
        ButtonType confirmar = new ButtonType(
                criarKeystore ? "Criar keystore" : "Desbloquear", ButtonBar.ButtonData.OK_DONE);
        dialogo.getDialogPane().getButtonTypes().addAll(confirmar, ButtonType.CANCEL);
        dialogo.getDialogPane().setContent(fonte.criarConteudo(criarKeystore));
        dialogo.setResultConverter(botao -> botao);
        dialogo.setOnShown(event -> TemaKataphyge.aplicar(dialogo.getDialogPane().getScene()));
        Button botaoConfirmar = (Button) dialogo.getDialogPane().lookupButton(confirmar);
        botaoConfirmar.addEventFilter(ActionEvent.ACTION, event -> {
            if (!fonte.capturarSenha(criarKeystore)) {
                event.consume();
            }
        });
        Optional<ButtonType> resultado = dialogo.showAndWait();
        fonte.limparCampos();
        if (resultado.filter(confirmar::equals).isPresent() && fonte.segredo != null) {
            return Optional.of(fonte);
        }
        fonte.close();
        return Optional.empty();
    }

    @Override
    public synchronized char[] obterSegredo() {
        if (fechado || segredo == null) {
            throw new IllegalStateException("A fonte de segredo foi encerrada");
        }
        return segredo.clone();
    }

    @Override
    public synchronized void close() {
        if (segredo != null) {
            Arrays.fill(segredo, '\0');
            segredo = null;
        }
        fechado = true;
    }

    private GridPane criarConteudo(boolean criarKeystore) {
        GridPane grade = new GridPane();
        grade.setHgap(10);
        grade.setVgap(10);
        grade.setPadding(new Insets(14));
        senha.setPromptText(criarKeystore
                ? "Mínimo de " + COMPRIMENTO_MINIMO + " caracteres"
                : "Senha do operador");
        grade.addRow(0, new Label("Senha"), senha);
        if (criarKeystore) {
            confirmacao.setPromptText("Digite a senha novamente");
            grade.addRow(1, new Label("Confirmar"), confirmacao);
            grade.add(new Label("A senha protege a identidade criptográfica local."), 0, 2, 2, 1);
        }
        return grade;
    }

    private boolean capturarSenha(boolean criarKeystore) {
        char[] primeira = senha.getText().toCharArray();
        char[] segunda = criarKeystore ? confirmacao.getText().toCharArray() : new char[0];
        try {
            if (primeira.length == 0 || (criarKeystore && primeira.length < COMPRIMENTO_MINIMO)) {
                senha.setPromptText(criarKeystore
                        ? "A senha precisa ter ao menos " + COMPRIMENTO_MINIMO + " caracteres"
                        : "A senha não pode estar vazia");
                return false;
            }
            if (criarKeystore && !iguais(primeira, segunda)) {
                confirmacao.setPromptText("As senhas não coincidem; tente novamente");
                return false;
            }
            synchronized (this) {
                if (segredo != null) {
                    Arrays.fill(segredo, '\0');
                }
                segredo = primeira.clone();
            }
            return true;
        } finally {
            Arrays.fill(primeira, '\0');
            Arrays.fill(segunda, '\0');
            limparCampos();
        }
    }

    private void limparCampos() {
        senha.clear();
        confirmacao.clear();
    }

    private static boolean iguais(char[] primeira, char[] segunda) {
        int diferenca = primeira.length ^ segunda.length;
        int limite = Math.max(primeira.length, segunda.length);
        for (int i = 0; i < limite; i++) {
            char a = i < primeira.length ? primeira[i] : 0;
            char b = i < segunda.length ? segunda[i] : 0;
            diferenca |= a ^ b;
        }
        return diferenca == 0;
    }
}
