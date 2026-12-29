package org.kataphyge.ui.componentes;

import java.io.IOException;
import java.util.Objects;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Window;
import org.kataphyge.core.api.IdentidadePublica;
import org.kataphyge.core.api.NoMalhaP2P;
import org.kataphyge.core.api.Papel;
import org.kataphyge.core.api.PeerConfiavel;
import org.kataphyge.core.api.RepositorioTruststore;
import org.kataphyge.core.api.RespostaReconciliacao;

/** Interface de gestão local de identidade, pareamento TOFU e peers confiáveis. */
public final class DialogoMalhaP2P extends Dialog<Void> {

    private final IdentidadePublica identidadeLocal;
    private final int portaLocal;
    private final int portaPareamentoLocal;
    private final RepositorioTruststore truststore;
    private final NoMalhaP2P noMalha;
    private final TextField campoHost = new TextField("127.0.0.1");
    private final TextField campoPorta = new TextField();
    private final ComboBox<Papel> campoPapel = new ComboBox<>();
    private final Label dadosRemotos = new Label("Consulte o certificado remoto para iniciar o pareamento.");
    private final Label estado = new Label();
    private final VBox listaPeers = new VBox(8);
    private final Button botaoConsultar = new Button("Consultar certificado");
    private final Button botaoConfirmar = new Button("Confirmar Pareamento");
    private volatile boolean encerrado;
    private IdentidadePublica identidadeRemota;
    private String hostRemoto;
    private int portaRemota;
    private Papel papelRemoto;

    public DialogoMalhaP2P(
            Window proprietaria,
            IdentidadePublica identidadeLocal,
            int portaLocal,
            int portaPareamentoLocal,
            RepositorioTruststore truststore,
            NoMalhaP2P noMalha) {
        this.identidadeLocal = Objects.requireNonNull(identidadeLocal, "identidadeLocal");
        this.portaLocal = validarPortaLocal(portaLocal);
        this.portaPareamentoLocal = validarPortaLocal(portaPareamentoLocal);
        this.truststore = Objects.requireNonNull(truststore, "truststore");
        this.noMalha = Objects.requireNonNull(noMalha, "noMalha");
        setTitle("Malha P2P — confiança local");
        setHeaderText("Identidade mTLS e peers confiáveis");
        initModality(Modality.APPLICATION_MODAL);
        if (proprietaria != null) {
            initOwner(proprietaria);
        }
        getDialogPane().getButtonTypes().add(new ButtonType("Fechar", ButtonBar.ButtonData.CANCEL_CLOSE));
        getDialogPane().setContent(criarConteudo());
        getDialogPane().setPrefWidth(700);
        getDialogPane().setPrefHeight(620);
        setResultConverter(botao -> null);
        setOnShown(event -> {
            encerrado = false;
            TemaKataphyge.aplicar(getDialogPane().getScene());
            carregarPeers();
        });
        setOnHidden(event -> encerrado = true);
    }

    private VBox criarConteudo() {
        String fingerprint = ValidacaoPareamento.fingerprint(identidadeLocal.fingerprintSha256());
        Label identidade = new Label("Instância: " + identidadeLocal.instanciaId()
                + "\nPapel: " + identidadeLocal.papel()
                + "\nEscuta operacional: " + portaLocal
                + "  •  Pareamento: " + portaPareamentoLocal
                + "\nFingerprint SHA-256: " + fingerprint);
        identidade.setWrapText(true);
        identidade.getStyleClass().add("tabular");
        Button copiar = new Button("Copiar fingerprint");
        copiar.setOnAction(event -> copiar(fingerprint));
        VBox identidadeCard = card("Identidade local", identidade, copiar);
        dadosRemotos.setWrapText(true);
        VBox identidadeRemotaCard = card("Certificado remoto", dadosRemotos);
        HBox conferencia = new HBox(8, identidadeCard, identidadeRemotaCard);
        HBox.setHgrow(identidadeCard, javafx.scene.layout.Priority.ALWAYS);
        HBox.setHgrow(identidadeRemotaCard, javafx.scene.layout.Priority.ALWAYS);
        identidadeCard.setMaxWidth(Double.MAX_VALUE);
        identidadeRemotaCard.setMaxWidth(Double.MAX_VALUE);

        campoPorta.setPromptText("Porta de pareamento");
        campoPapel.getItems().setAll(Papel.values());
        campoPapel.getSelectionModel().selectFirst();
        GridPane formulario = new GridPane();
        formulario.setHgap(9);
        formulario.setVgap(8);
        formulario.addRow(0, new Label("Host"), campoHost);
        formulario.addRow(1, new Label("Porta de pareamento"), campoPorta);
        formulario.addRow(2, new Label("Papel esperado"), campoPapel);
        GridPane.setHgrow(campoHost, javafx.scene.layout.Priority.ALWAYS);
        HBox acoesPareamento = new HBox(8, botaoConsultar, botaoConfirmar);
        acoesPareamento.setAlignment(Pos.CENTER_LEFT);
        botaoConfirmar.setVisible(false);
        botaoConfirmar.setManaged(false);
        botaoConsultar.setOnAction(event -> consultarCertificado());
        botaoConfirmar.setOnAction(event -> confirmarPareamento());
        VBox pareamentoCard = card("Pareamento explícito (TOFU)", formulario, acoesPareamento);

        listaPeers.getStyleClass().add("peer-list");
        ScrollPane peersScroll = new ScrollPane(listaPeers);
        peersScroll.setFitToWidth(true);
        peersScroll.setPrefViewportHeight(170);
        VBox peersCard = card("Peers confiáveis", peersScroll);

        estado.setWrapText(true);
        estado.getStyleClass().add("muted");
        VBox conteudo = new VBox(12, conferencia, pareamentoCard, peersCard, estado);
        conteudo.setPadding(new Insets(14));
        return conteudo;
    }

    private void consultarCertificado() {
        definirPareamentoRemoto(null, null, 0, null);
        final String host;
        final int porta;
        final Papel papel;
        try {
            host = ValidacaoPareamento.host(campoHost.getText());
            porta = ValidacaoPareamento.porta(campoPorta.getText());
            papel = ValidacaoPareamento.papel(campoPapel.getValue());
        } catch (IllegalArgumentException e) {
            mostrarEstado(e.getMessage(), true);
            return;
        }
        definirEstado("Consultando certificado remoto…", false);
        int portaOperacional = porta - 1;
        executar("consultar-certificado",
                () -> noMalha.obterCertificadoRemoto(host, portaOperacional), identidade -> {
            if (identidade.papel() != papel) {
                mostrarEstado("O certificado remoto apresenta o papel " + identidade.papel()
                        + ", não " + papel + ".", true);
                return;
            }
            String fingerprint = ValidacaoPareamento.fingerprint(identidade.fingerprintSha256());
            definirPareamentoRemoto(identidade, host, porta, papel);
            dadosRemotos.setText("Instância: " + identidade.instanciaId()
                    + "\nPapel certificado: " + identidade.papel()
                    + "\nFingerprint SHA-256: " + fingerprint
                    + "\nCompare com o operador remoto antes de confirmar.");
            mostrarEstado("Certificado recebido. Nenhuma confiança foi gravada ainda.", false);
        });
    }

    private void confirmarPareamento() {
        IdentidadePublica remota = identidadeRemota;
        String host = hostRemoto;
        int porta = portaRemota;
        Papel papel = papelRemoto;
        if (remota == null || host == null || papel == null) {
            mostrarEstado("Consulte novamente o certificado antes de confirmar.", true);
            return;
        }
        String fingerprint;
        try {
            fingerprint = ValidacaoPareamento.fingerprint(remota.fingerprintSha256());
        } catch (IllegalArgumentException e) {
            mostrarEstado("Fingerprint remoto inválido; pareamento cancelado.", true);
            return;
        }
        definirEstado("Confirmando o fingerprint explicitamente…", false);
        int portaOperacional = porta - 1;
        executar("confirmar-pareamento",
                () -> noMalha.confirmarPareamento(host, portaOperacional, papel, fingerprint), peer -> {
            if (!peer.instanciaId().equals(remota.instanciaId())
                    || peer.papelEsperado() != papel
                    || !peer.host().equals(host)
                    || peer.porta() != portaOperacional
                    || !ValidacaoPareamento.fingerprint(peer.fingerprintSha256()).equals(fingerprint)) {
                mostrarEstado("A identidade confirmada diverge do certificado exibido.", true);
                return;
            }
            definirPareamentoRemoto(null, null, 0, null);
            mostrarEstado("Pareamento confirmado para " + peer.instanciaId() + ".", false);
            carregarPeers();
        });
    }

    private void carregarPeers() {
        executar("listar-peers", truststore::listarPeersConfiaveis, peers -> {
            listaPeers.getChildren().clear();
            if (peers.isEmpty()) {
                listaPeers.getChildren().add(new Label("Nenhum peer confiável."));
                return;
            }
            peers.stream()
                    .sorted(java.util.Comparator.comparing(peer -> peer.instanciaId().toString()))
                    .forEach(peer -> listaPeers.getChildren().add(criarPeer(peer)));
        });
    }

    private VBox criarPeer(PeerConfiavel peer) {
        Label dados = new Label("Instância: " + peer.instanciaId()
                + "\nPapel: " + peer.papelEsperado()
                + "\nPorta operacional / pareamento: " + peer.porta() + " / " + (peer.porta() + 1)
                + "\nFingerprint: " + ValidacaoPareamento.fingerprint(peer.fingerprintSha256()));
        dados.setWrapText(true);
        Button reconciliar = new Button("Reconciliar agora");
        Button revogar = new Button("Revogar");
        reconciliar.setOnAction(event -> reconciliar(peer));
        revogar.setOnAction(event -> revogar(peer));
        HBox acoes = new HBox(8, reconciliar, revogar);
        acoes.setAlignment(Pos.CENTER_LEFT);
        return card(peer.papelEsperado().name(), dados, acoes);
    }

    private void reconciliar(PeerConfiavel peer) {
        definirEstado("Reconciliando com " + peer.instanciaId() + "…", false);
        executar("reconciliar", () -> noMalha.reconciliar(peer), resposta -> {
            int quantidade = resposta.eventos().size();
            String modo = resposta.snapshotCompleto() ? "snapshot" : "delta";
            mostrarEstado("Reconciliação " + modo + " concluída: " + quantidade + " evento(s).", false);
        });
    }

    private void revogar(PeerConfiavel peer) {
        Alert confirmacao = new Alert(Alert.AlertType.CONFIRMATION);
        confirmacao.initOwner(getDialogPane().getScene().getWindow());
        confirmacao.setTitle("Revogar confiança");
        confirmacao.setHeaderText("Revogar peer " + peer.instanciaId() + "?");
        confirmacao.setContentText("O fingerprint atual será bloqueado até a regeneração da identidade.");
        confirmacao.setOnShown(event -> TemaKataphyge.aplicar(confirmacao.getDialogPane().getScene()));
        if (confirmacao.showAndWait().filter(ButtonType.OK::equals).isEmpty()) {
            return;
        }
        definirEstado("Revogando peer…", false);
        executar("revogar-peer", () -> {
            truststore.revogar(peer.instanciaId());
            return peer.instanciaId();
        }, instanciaId -> {
            mostrarEstado("Confiança revogada para " + instanciaId + ".", false);
            carregarPeers();
        });
    }

    private <T> void executar(String nome, Operacao<T> operacao, Consumer<T> sucesso) {
        Thread.ofVirtual().name("ui-malha-" + nome).start(() -> {
            try {
                T resultado = operacao.executar();
                Platform.runLater(() -> {
                    if (!encerrado) {
                        sucesso.accept(resultado);
                    }
                });
            } catch (IOException | RuntimeException e) {
                String mensagem = mensagemSegura(e);
                Platform.runLater(() -> {
                    if (!encerrado) {
                        mostrarEstado(mensagem, true);
                    }
                });
            }
        });
    }

    private void definirPareamentoRemoto(
            IdentidadePublica identidade, String host, int porta, Papel papel) {
        identidadeRemota = identidade;
        hostRemoto = host;
        portaRemota = porta;
        papelRemoto = papel;
        boolean pronto = identidade != null;
        botaoConfirmar.setVisible(pronto);
        botaoConfirmar.setManaged(pronto);
    }

    private void mostrarEstado(String texto, boolean erro) {
        definirEstado(texto, erro);
    }

    private void definirEstado(String texto, boolean erro) {
        estado.setText(texto);
        estado.getStyleClass().removeAll("erro", "ok");
        estado.getStyleClass().add(erro ? "erro" : "ok");
    }

    private static void copiar(String texto) {
        ClipboardContent conteudo = new ClipboardContent();
        conteudo.putString(texto);
        Clipboard.getSystemClipboard().setContent(conteudo);
    }

    private static VBox card(String titulo, javafx.scene.Node... conteudo) {
        Label rotulo = new Label(titulo);
        rotulo.getStyleClass().add("card-title");
        VBox caixa = new VBox(8, rotulo);
        caixa.getChildren().addAll(conteudo);
        caixa.getStyleClass().add("cockpit-card");
        return caixa;
    }

    private static int validarPortaLocal(int porta) {
        if (porta < 1 || porta > 65_535) {
            throw new IllegalArgumentException("Porta local inválida");
        }
        return porta;
    }

    private static String mensagemSegura(Exception erro) {
        String mensagem = erro.getMessage();
        if (mensagem == null || mensagem.isBlank()) {
            return "Operação da malha falhou (" + erro.getClass().getSimpleName() + ").";
        }
        String segura = mensagem.replaceAll("[\\p{Cntrl}&&[^\\r\\n\\t]]", " ").strip();
        return segura.length() > 240 ? segura.substring(0, 240) + "…" : segura;
    }

    @FunctionalInterface
    private interface Operacao<T> {
        T executar() throws IOException;
    }
}
