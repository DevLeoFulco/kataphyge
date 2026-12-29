package org.kataphyge.ui.componentes;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import javafx.application.Platform;
import javafx.concurrent.Worker;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceDialog;
import javafx.scene.control.Label;
import javafx.scene.control.Separator;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.web.WebEngine;
import javafx.scene.web.WebView;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Window;
import netscape.javascript.JSObject;
import org.kataphyge.core.api.NivelPrevisibilidade;
import org.kataphyge.core.api.PayloadFluxoAgregado;
import org.kataphyge.core.api.PayloadRiscoDetectado;
import org.kataphyge.core.api.PayloadSimulacao;
import org.kataphyge.core.api.ProvedorDeTilesPublicos;
import org.kataphyge.core.api.TipoRisco;
import org.kataphyge.ui.mapa.ProvedorDeTiles;
import org.kataphyge.ui.mapa.ServidorLocalDoMapa;
import org.kataphyge.ui.componentes.interno.PonteJava;

/** Mapa OpenLayers compartilhado pelos desktops, com servidor local e camadas tipadas. */
public final class ComponenteMapaTatico extends VBox implements AutoCloseable {

    private static final List<String> ARQUIVOS_DO_MAPA =
            List.of("index.html", "ol.js", "ol.css", "poc.js", "poc.css", "diagnostico.js", "mundo.geojson");
    private static final int LIMITE_EVENTOS_CAMADA = 20_000;

    private final Ouvinte ouvinte;
    private final ServidorLocalDoMapa servidor;
    private final WebView webView = new WebView();
    private final WebEngine motor = webView.getEngine();
    private final Label estado = new Label("Iniciando servidor local do mapa…");
    private final Label tilesOffline = new Label("Sem tiles offline");
    private final Map<String, Boolean> visibilidade = new HashMap<>();
    private final Map<Long, PayloadRiscoDetectado> riscosPorId = new HashMap<>();
    private List<PayloadFluxoAgregado> fluxos = List.of();
    private List<PayloadRiscoDetectado> riscos = List.of();
    private List<PayloadSimulacao> simulacoes = List.of();
    private PonteJava ponte;
    private boolean paginaCarregada;
    private boolean fechado;

    public ComponenteMapaTatico() throws IOException {
        this(new Ouvinte() { });
    }

    public ComponenteMapaTatico(Ouvinte ouvinte) throws IOException {
        this.ouvinte = Objects.requireNonNull(ouvinte, "ouvinte");
        visibilidade.put("grade", true);
        visibilidade.put("vetor", true);
        visibilidade.put("tiles", false);
        visibilidade.put("raios", true);
        visibilidade.put("marcadores", true);
        visibilidade.put("fluxos", true);
        visibilidade.put("riscos", true);
        visibilidade.put("simulacoes", true);

        servidor = new ServidorLocalDoMapa();
        servidor.configurarProvedorDeTilesPublicos(ProvedorDeTilesPublicos.carregar());
        servidor.iniciar();
        setSpacing(0);
        getChildren().addAll(criarFerramentas(), webView);
        VBox.setVgrow(webView, Priority.ALWAYS);
        webView.setContextMenuEnabled(false);
        conectarCarregamento();
        verificarArquivosDoMapa();
        motor.load(servidor.urlBase());
    }

    public void irPara(double latitude, double longitude, double zoom) {
        exigirThreadFx();
        if (!Double.isFinite(latitude) || latitude < -90 || latitude > 90
                || !Double.isFinite(longitude) || longitude < -180 || longitude > 180
                || !Double.isFinite(zoom) || zoom < 1 || zoom > 19) {
            throw new IllegalArgumentException("Coordenadas ou zoom fora da faixa permitida");
        }
        if (!Boolean.TRUE.equals(chamarJs("kataphygeIrPara", latitude, longitude, zoom))) {
            relatarEstado("O mapa recusou a navegação.", true);
        }
    }

    public void exibirFluxos(List<PayloadFluxoAgregado> eventos) {
        exigirThreadFx();
        fluxos = copiarLimitado(eventos, "fluxos");
        if (paginaCarregada) {
            renderizarFluxos();
        }
    }

    public void exibirRiscos(List<PayloadRiscoDetectado> eventos) {
        exigirThreadFx();
        riscos = copiarLimitado(eventos, "riscos");
        riscosPorId.clear();
        for (int i = 0; i < riscos.size(); i++) {
            riscosPorId.put((long) i + 1, riscos.get(i));
        }
        if (paginaCarregada) {
            renderizarRiscos();
        }
    }

    public void exibirSimulacoes(List<PayloadSimulacao> eventos) {
        exigirThreadFx();
        simulacoes = copiarLimitado(eventos, "simulações");
        if (paginaCarregada) {
            renderizarSimulacoes();
        }
    }

    public void limparFluxos() {
        exibirFluxos(List.of());
    }

    public void limparRiscos() {
        exibirRiscos(List.of());
    }

    public void limparSimulacoes() {
        exibirSimulacoes(List.of());
    }

    public void definirCamada(String camada, boolean visivel) {
        exigirThreadFx();
        if (!visibilidade.containsKey(camada)) {
            throw new IllegalArgumentException("Camada desconhecida");
        }
        visibilidade.put(camada, visivel);
        if (paginaCarregada && !Boolean.TRUE.equals(chamarJs("kataphygeSetCamada", camada, visivel))) {
            relatarEstado("O mapa recusou a alteração da camada " + camada + ".", true);
        }
    }

    public long adicionarMarcador(
            double latitude,
            double longitude,
            String local,
            TipoRisco tipo,
            NivelPrevisibilidade previsibilidade,
            double raioMetros,
            String metodo) {
        exigirThreadFx();
        Objects.requireNonNull(tipo, "tipo");
        Objects.requireNonNull(previsibilidade, "previsibilidade");
        Objects.requireNonNull(local, "local");
        if (!Double.isFinite(latitude) || latitude < -90 || latitude > 90
                || !Double.isFinite(longitude) || longitude < -180 || longitude > 180
                || !Double.isFinite(raioMetros) || raioMetros < 50 || raioMetros > 50_000) {
            throw new IllegalArgumentException("Marcador fora dos limites permitidos");
        }
        if (!List.of("tactical", "circle", "icon", "overlay").contains(metodo)) {
            throw new IllegalArgumentException("Estilo de marcador inválido");
        }
        Object resultado = chamarJs("kataphygeAdicionarMarcador",
                latitude, longitude, local, tipo.id(), tipo.toString(), tipo.simbolo(),
                previsibilidade.id(), previsibilidade.toString(), previsibilidade.cor(),
                previsibilidade.corPreenchimento(), previsibilidade.corContorno(),
                raioMetros, metodo);
        if (resultado instanceof Number id && id.longValue() > 0) {
            return id.longValue();
        }
        throw new IllegalStateException("O mapa recusou o marcador");
    }

    public boolean atualizarRaioMarcador(long id, double raioMetros) {
        exigirThreadFx();
        if (id <= 0 || !Double.isFinite(raioMetros) || raioMetros < 50 || raioMetros > 50_000) {
            return false;
        }
        return Boolean.TRUE.equals(chamarJs("kataphygeAtualizarRaio", (double) id, raioMetros));
    }

    public void definirRaioPadrao(double raioMetros) {
        exigirThreadFx();
        if (!Double.isFinite(raioMetros) || raioMetros < 50 || raioMetros > 50_000) {
            throw new IllegalArgumentException("Raio fora do intervalo permitido");
        }
        chamarJs("kataphygeDefinirRaioPadrao", raioMetros);
    }

    public int limparMarcadores() {
        exigirThreadFx();
        Object resultado = chamarJs("kataphygeLimparMarcadores");
        return resultado instanceof Number quantidade ? quantidade.intValue() : -1;
    }

    public int contagemMarcadores() {
        exigirThreadFx();
        Object resultado = chamarJs("kataphygeContagemMarcadores");
        return resultado instanceof Number quantidade ? quantidade.intValue() : 0;
    }

    public void selecionarMetodoMarcador(String metodo) {
        exigirThreadFx();
        if (!List.of("tactical", "circle", "icon", "overlay").contains(metodo)) {
            throw new IllegalArgumentException("Estilo de marcador inválido");
        }
        chamarJs("kataphygeSelecionarMetodo", metodo);
    }

    @Override
    public void close() {
        if (!fechado) {
            fechado = true;
            servidor.close();
        }
    }

    private VBox criarFerramentas() {
        ToggleButton online = new ToggleButton("Base Online (OSM)");
        online.setTooltip(new Tooltip("Ativa tiles OSM somente após opt-in explícito."));
        online.setOnAction(event -> alternarOnline(online.isSelected()));
        Button offline = new Button("Tiles offline…");
        offline.setOnAction(event -> escolherTiles());
        ToggleButton diagnostico = new ToggleButton("Diagnóstico");
        diagnostico.setOnAction(event ->
                chamarJs("kataphygeAlternarDiagnostico", diagnostico.isSelected()));

        HBox base = new HBox(8, online, offline, new Separator(), diagnostico, tilesOffline);
        base.setAlignment(Pos.CENTER_LEFT);
        base.setPadding(new Insets(7, 10, 5, 10));
        base.getStyleClass().add("top-bar");

        FlowPane controlesCamada = new FlowPane(6, 5);
        controlesCamada.setPadding(new Insets(0, 10, 7, 10));
        controlesCamada.getStyleClass().add("mapa-camadas");
        adicionarToggle(controlesCamada, "Grade", "grade", true);
        adicionarToggle(controlesCamada, "Vetor urbano", "vetor", true);
        adicionarToggle(controlesCamada, "Tiles", "tiles", false);
        adicionarToggle(controlesCamada, "Fluxos agregados", "fluxos", true);
        adicionarToggle(controlesCamada, "Riscos / raios", "riscos", true);
        adicionarToggle(controlesCamada, "Raios POC", "raios", true);
        adicionarToggle(controlesCamada, "Marcadores", "marcadores", true);
        adicionarToggle(controlesCamada, "Simulações", "simulacoes", true);

        estado.setPadding(new Insets(3, 10, 5, 10));
        estado.getStyleClass().add("muted");
        return new VBox(base, controlesCamada, estado);
    }

    private void adicionarToggle(FlowPane controles, String rotulo, String id, boolean selecionado) {
        CheckBox caixa = new CheckBox(rotulo);
        caixa.setSelected(selecionado);
        caixa.selectedProperty().addListener((observavel, anterior, atual) ->
                definirCamada(id, atual));
        controles.getChildren().add(caixa);
    }

    private void conectarCarregamento() {
        motor.getLoadWorker().stateProperty().addListener((observavel, anterior, novo) -> {
            if (novo == Worker.State.SUCCEEDED) {
                conectarPonte();
            } else if (novo == Worker.State.FAILED) {
                relatarEstado("Falha ao carregar o mapa local.", true);
            }
        });
        motor.locationProperty().addListener((observavel, anterior, novo) -> {
            if (novo != null && !novo.isEmpty() && !"about:blank".equals(novo)
                    && !novo.startsWith(servidor.urlBase())) {
                Platform.runLater(() -> motor.load(servidor.urlBase()));
            }
        });
    }

    private void conectarPonte() {
        try {
            Object janela = motor.executeScript("window");
            if (!(janela instanceof JSObject js)) {
                throw new IllegalStateException("WebView não disponibilizou a janela JavaScript");
            }
            ponte = new PonteJava(new PonteJava.Ouvinte() {
                @Override
                public void webGl(boolean webgl, boolean webgl2, String renderer) {
                    Platform.runLater(() -> ouvinte.aoWebGl(webgl, webgl2, renderer));
                }

                @Override
                public void estado(String texto) {
                    Platform.runLater(() -> relatarEstado(texto, false));
                }

                @Override
                public void clique(double latitude, double longitude, double raioMetros, String idMarcador) {
                    Platform.runLater(() -> ouvinte.aoClique(latitude, longitude, raioMetros, idMarcador));
                }

                @Override
                public void cursor(double latitude, double longitude, double zoom) {
                    Platform.runLater(() -> ouvinte.aoCursor(latitude, longitude, zoom));
                }

                @Override
                public void errosJs(int quantidade) {
                    Platform.runLater(() -> ouvinte.aoErroJavaScript(quantidade));
                }

                @Override
                public void marcadorSelecionado(
                        long id, String local, TipoRisco tipoRisco, NivelPrevisibilidade previsibilidade,
                        double raioMetros, double latitude, double longitude) {
                    Platform.runLater(() -> ouvinte.aoMarcadorSelecionado(
                            id, local, tipoRisco, previsibilidade, raioMetros, latitude, longitude));
                }

                @Override
                public void riscoSelecionado(long id) {
                    PayloadRiscoDetectado risco = riscosPorId.get(id);
                    if (risco != null) {
                        Platform.runLater(() -> ouvinte.aoRiscoSelecionado(risco));
                    }
                }
            });
            js.setMember("javaBridge", ponte);
            js.call("kataphygeConectarPonte");
            paginaCarregada = true;
            visibilidade.forEach((id, visivel) -> js.call("kataphygeSetCamada", id, visivel));
            renderizarFluxos();
            renderizarRiscos();
            renderizarSimulacoes();
        } catch (RuntimeException e) {
            relatarEstado("Falha ao conectar a ponte Java ↔ JS.", true);
        }
    }

    private void renderizarFluxos() {
        if (!Boolean.TRUE.equals(chamarJs("kataphygeLimparFluxos"))) {
            relatarEstado("Não foi possível limpar a camada de fluxos.", true);
            return;
        }
        for (PayloadFluxoAgregado fluxo : fluxos) {
            if (!Boolean.TRUE.equals(chamarJs("kataphygeAdicionarFluxo",
                    fluxo.latitude(), fluxo.longitude(), fluxo.tamanhoCelulaMetros(),
                    fluxo.inicioJanela().toString(), fluxo.fimJanela().toString(), fluxo.contagem()))) {
                relatarEstado("A camada de fluxos recusou um payload.", true);
                return;
            }
        }
    }

    private void renderizarRiscos() {
        if (!Boolean.TRUE.equals(chamarJs("kataphygeLimparRiscos"))) {
            relatarEstado("Não foi possível limpar a camada de riscos.", true);
            return;
        }
        riscosPorId.clear();
        for (int i = 0; i < riscos.size(); i++) {
            long id = (long) i + 1;
            PayloadRiscoDetectado risco = riscos.get(i);
            riscosPorId.put(id, risco);
            TipoRisco tipo = risco.tipoRisco();
            NivelPrevisibilidade nivel = risco.previsibilidade();
            if (!Boolean.TRUE.equals(chamarJs("kataphygeAdicionarRisco",
                    id, risco.latitude(), risco.longitude(), risco.raioMetros(),
                    tipo.id(), tipo.toString(), tipo.simbolo(), nivel.id(), nivel.toString(),
                    nivel.cor(), nivel.corPreenchimento(), nivel.corContorno()))) {
                relatarEstado("A camada de riscos recusou um payload.", true);
                return;
            }
        }
    }

    private void renderizarSimulacoes() {
        if (!Boolean.TRUE.equals(chamarJs("kataphygeLimparSimulacoes"))) {
            relatarEstado("Não foi possível limpar a camada de simulações.", true);
            return;
        }
        for (PayloadSimulacao simulacao : simulacoes) {
            if (!Boolean.TRUE.equals(chamarJs("kataphygeAdicionarSimulacao",
                    simulacao.cenario(), simulacao.resultado(), simulacao.latitude(),
                    simulacao.longitude(), simulacao.raioMetros()))) {
                relatarEstado("A camada de simulações recusou um payload.", true);
                return;
            }
        }
    }

    private void alternarOnline(boolean habilitado) {
        servidor.definirModoOnlineHabilitado(habilitado);
        chamarJs("kataphygeDefinirModoOnline", habilitado);
        if (habilitado) {
            definirCamada("tiles", true);
        }
    }

    private void escolherTiles() {
        Window proprietaria = getScene() == null ? null : getScene().getWindow();
        ChoiceDialog<String> formato =
                new ChoiceDialog<>("Pasta de tiles", "Pasta de tiles", "Arquivo ZIP");
        formato.setTitle("Carregar tiles offline");
        formato.setHeaderText("Fonte local XYZ no formato {z}/{x}/{y}.png.");
        formato.setContentText("Tipo de fonte:");
        if (proprietaria != null) {
            formato.initOwner(proprietaria);
        }
        formato.setOnShown(event -> TemaKataphyge.aplicar(formato.getDialogPane().getScene()));
        formato.showAndWait().ifPresent(escolha -> {
            try {
                ProvedorDeTiles provedor;
                if ("Pasta de tiles".equals(escolha)) {
                    DirectoryChooser seletor = new DirectoryChooser();
                    seletor.setTitle("Selecionar pasta XYZ");
                    java.io.File pasta = seletor.showDialog(proprietaria);
                    if (pasta == null) {
                        return;
                    }
                    provedor = ProvedorDeTiles.deDiretorio(pasta.toPath());
                } else {
                    FileChooser seletor = new FileChooser();
                    seletor.setTitle("Selecionar ZIP de tiles");
                    seletor.getExtensionFilters().add(
                            new FileChooser.ExtensionFilter("Arquivo ZIP", "*.zip"));
                    java.io.File arquivo = seletor.showOpenDialog(proprietaria);
                    if (arquivo == null) {
                        return;
                    }
                    provedor = ProvedorDeTiles.deZip(arquivo.toPath());
                }
                servidor.configurarProvedorDeTiles(provedor);
                tilesOffline.setText(provedor.nome());
                definirCamada("tiles", true);
            } catch (IOException e) {
                relatarEstado("Não foi possível carregar tiles offline: " + mensagemSegura(e), true);
            }
        });
    }

    private void verificarArquivosDoMapa() {
        List<String> ausentes = ARQUIVOS_DO_MAPA.stream()
                .filter(nome -> ComponenteMapaTatico.class.getResource("/mapa/" + nome) == null)
                .toList();
        if (!ausentes.isEmpty()) {
            relatarEstado("Recursos locais do mapa ausentes: " + ausentes, true);
        }
    }

    private Object chamarJs(String funcao, Object... argumentos) {
        if (!paginaCarregada || motor.getDocument() == null) {
            return null;
        }
        try {
            Object janela = motor.executeScript("window");
            if (janela instanceof JSObject js) {
                return js.call(funcao, argumentos);
            }
            return null;
        } catch (RuntimeException e) {
            relatarEstado("Erro na camada cartográfica.", true);
            return null;
        }
    }

    private void relatarEstado(String texto, boolean erro) {
        estado.setText(texto);
        estado.getStyleClass().removeAll("erro", "ok");
        estado.getStyleClass().add(erro ? "erro" : "ok");
        ouvinte.aoEstado(texto);
    }

    private static <T> List<T> copiarLimitado(List<T> entrada, String nome) {
        Objects.requireNonNull(entrada, nome);
        if (entrada.size() > LIMITE_EVENTOS_CAMADA) {
            throw new IllegalArgumentException("A camada " + nome + " excede o limite de itens");
        }
        return List.copyOf(entrada);
    }

    private static void exigirThreadFx() {
        if (!Platform.isFxApplicationThread()) {
            throw new IllegalStateException("Operação do mapa deve ocorrer na JavaFX Application Thread");
        }
    }

    private static String mensagemSegura(IOException erro) {
        String mensagem = erro.getMessage();
        if (mensagem == null || mensagem.isBlank()) {
            return erro.getClass().getSimpleName();
        }
        String segura = mensagem.replaceAll("[\\p{Cntrl}&&[^\\r\\n\\t]]", " ");
        return segura.length() > 200 ? segura.substring(0, 200) : segura;
    }

    public interface Ouvinte {
        default void aoWebGl(boolean webgl, boolean webgl2, String renderer) { }

        default void aoEstado(String texto) { }

        default void aoClique(double latitude, double longitude, double raioMetros, String idMarcador) { }

        default void aoCursor(double latitude, double longitude, double zoom) { }

        default void aoErroJavaScript(int quantidade) { }

        default void aoMarcadorSelecionado(
                long id, String local, TipoRisco tipo, NivelPrevisibilidade previsibilidade,
                double raioMetros, double latitude, double longitude) { }

        default void aoRiscoSelecionado(PayloadRiscoDetectado risco) { }
    }
}
