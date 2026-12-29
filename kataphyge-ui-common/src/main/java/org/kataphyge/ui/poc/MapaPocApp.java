package org.kataphyge.ui.poc;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javafx.application.Application;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Separator;
import javafx.scene.control.Slider;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import org.kataphyge.core.api.NivelPrevisibilidade;
import org.kataphyge.core.api.TipoRisco;
import org.kataphyge.ui.componentes.ComponenteMapaTatico;
import org.kataphyge.ui.componentes.TemaKataphyge;

/** Cockpit tático local do POC JavaFX + OpenLayers Canvas 2D. */
public class MapaPocApp extends Application {

    private final Label coordenadaCursor = new Label("Lat —  |  Lng —  |  Zoom —");
    private final Label rotuloStatus = new Label("Iniciando servidor local...");
    private final Label rotuloUltimoClique = new Label("Nenhum clique registrado");
    private final Label rotuloMarcadores = new Label("0 marcadores");
    private final Label rotuloEstadoMapa = new Label("Mapa: aguardando a página...");
    private final Label rotuloErros = new Label("Erros JS: 0");
    private final TextField campoLat = new TextField("10");
    private final TextField campoLng = new TextField("0");
    private final TextField campoZoom = new TextField("2.2");
    private final TextField campoLocal = new TextField();
    private final ComboBox<TipoRisco> campoTipoRisco = new ComboBox<>();
    private final ComboBox<NivelPrevisibilidade> campoPrevisibilidade = new ComboBox<>();
    private final ComboBox<String> seletorEstiloMarcador = new ComboBox<>();
    private final TextField campoRaio = new TextField("350");
    private final Slider sliderRaio = new Slider(50, 50_000, 350);
    private final javafx.scene.control.ToggleButton marcarAoClicar =
            new javafx.scene.control.ToggleButton("Marcar ao clicar no mapa");
    private final Label rotuloEventosAnteriores = new Label("Nenhuma consulta regional");
    private final DateTimeFormatter formatoDataHistorico =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    private ComponenteMapaTatico mapaTatico;
    private Stage palco;
    private VBox sidebar;
    private ScrollPane painelLateral;
    private Stage janelaHistorico;
    private TextArea textoHistorico;
    private RepositorioHistoricoRegional repositorioHistorico;
    private Long marcadorSelecionadoId;
    private final Map<Long, RepositorioHistoricoRegional.EventoRegional> eventosMarcadoresSessao =
            new HashMap<>();
    private double latitudeConsulta;
    private double longitudeConsulta;
    private double raioConsulta = 350;
    private String idConsultaExclusao;

    @Override
    public void start(Stage palco) throws Exception {
        this.palco = palco;
        repositorioHistorico = new RepositorioHistoricoEmMemoria();
        mapaTatico = new ComponenteMapaTatico(criarOuvinteMapa());

        sidebar = criarSidebar();
        painelLateral = new ScrollPane(sidebar);
        painelLateral.setFitToWidth(true);
        painelLateral.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        painelLateral.setVbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
        painelLateral.getStyleClass().add("sidebar-scroll");
        BorderPane areaCentral = new BorderPane(mapaTatico);
        areaCentral.setRight(painelLateral);

        BorderPane raiz = new BorderPane(areaCentral);
        raiz.setTop(criarHeader());
        raiz.setBottom(criarBarraStatus());
        Scene cena = new Scene(raiz, 1380, 850);
        palco.setTitle("KATAPHYGE — Console Cartográfico");
        palco.setMinWidth(1050);
        palco.setMinHeight(700);
        palco.setScene(cena);
        TemaKataphyge.aplicar(palco);
        palco.show();
        criarJanelaHistorico();
        atualizarBarraEstado();
    }

    @Override
    public void stop() {
        if (mapaTatico != null) {
            mapaTatico.close();
        }
    }

    private HBox criarHeader() {
        Label marca = new Label("KATAPHYGE");
        marca.getStyleClass().add("brand-title");
        Label subtitulo = new Label("Console Cartográfico  •  OpenLayers Canvas 2D");
        subtitulo.getStyleClass().add("muted");
        VBox identidade = new VBox(1, marca, subtitulo);
        identidade.setAlignment(Pos.CENTER_LEFT);

        coordenadaCursor.getStyleClass().addAll("coordinate-readout", "tabular");
        HBox.setHgrow(coordenadaCursor, Priority.ALWAYS);

        javafx.scene.control.ToggleButton painel = new javafx.scene.control.ToggleButton("Painel");
        painel.setSelected(true);
        painel.setOnAction(event -> {
            boolean visivel = painel.isSelected();
            painelLateral.setVisible(visivel);
            painelLateral.setManaged(visivel);
        });

        HBox header = new HBox(12, identidade, new Separator(), coordenadaCursor, painel);
        header.setAlignment(Pos.CENTER_LEFT);
        header.setPadding(new Insets(0, 18, 0, 20));
        header.setPrefHeight(52);
        header.setMinHeight(52);
        header.getStyleClass().add("top-bar");
        return header;
    }

    private VBox criarSidebar() {
        Button mundo = new Button("Mapa-Múndi");
        Button saoPaulo = new Button("São Paulo");
        Button recife = new Button("Recife");
        mundo.setOnAction(event -> navegarPara(10, 0, 2.2));
        saoPaulo.setOnAction(event -> navegarPara(-23.55, -46.63, 16));
        recife.setOnAction(event -> navegarPara(-8.05, -34.88, 16));
        GridPane regioes = new GridPane();
        regioes.setHgap(8);
        regioes.setVgap(6);
        regioes.add(mundo, 0, 0);
        regioes.add(saoPaulo, 1, 0);
        regioes.add(recife, 0, 1);
        regioes.getStyleClass().add("region-buttons");

        campoLat.setPromptText("Latitude");
        campoLng.setPromptText("Longitude");
        campoZoom.setPromptText("Zoom");
        campoLat.setId("latitude");
        campoLng.setId("longitude");
        campoZoom.setId("zoom");
        campoZoom.setPrefColumnCount(5);
        GridPane coordenadas = new GridPane();
        coordenadas.setHgap(8);
        coordenadas.setVgap(6);
        coordenadas.add(new Label("Lat"), 0, 0);
        coordenadas.add(campoLat, 1, 0);
        coordenadas.add(new Label("Lng"), 0, 1);
        coordenadas.add(campoLng, 1, 1);
        coordenadas.add(new Label("Zoom"), 0, 2);
        coordenadas.add(campoZoom, 1, 2);
        GridPane.setHgrow(campoLat, Priority.ALWAYS);
        GridPane.setHgrow(campoLng, Priority.ALWAYS);
        campoLat.setMaxWidth(Double.MAX_VALUE);
        campoLng.setMaxWidth(Double.MAX_VALUE);

        Button irPara = new Button("Ir para");
        irPara.getStyleClass().add("button-primary");
        irPara.setMaxWidth(Double.MAX_VALUE);
        irPara.setOnAction(event -> irPara());
        Button adicionar = new Button("+ Marcador");
        adicionar.getStyleClass().add("button-secondary");
        adicionar.setMaxWidth(Double.MAX_VALUE);
        adicionar.setOnAction(event -> adicionarMarcador());
        HBox acoes = new HBox(8, irPara, adicionar);
        HBox.setHgrow(irPara, Priority.ALWAYS);
        HBox.setHgrow(adicionar, Priority.ALWAYS);
        VBox navegacao = card("Navegação", regioes, coordenadas, acoes);

        campoLocal.setPromptText("Local / descrição curta");
        campoTipoRisco.getItems().setAll(TipoRisco.values());
        campoTipoRisco.getSelectionModel().selectFirst();
        campoTipoRisco.setMaxWidth(Double.MAX_VALUE);
        campoPrevisibilidade.getItems().setAll(NivelPrevisibilidade.values());
        campoPrevisibilidade.getSelectionModel().selectFirst();
        campoPrevisibilidade.setMaxWidth(Double.MAX_VALUE);
        campoRaio.setPrefColumnCount(8);
        campoRaio.setTooltip(new Tooltip("Entre 50 e 50000 metros"));
        sliderRaio.setBlockIncrement(50);
        sliderRaio.setMajorTickUnit(10_000);
        sliderRaio.setShowTickMarks(true);
        sliderRaio.setShowTickLabels(true);
        sliderRaio.valueProperty().addListener((observable, anterior, novo) -> {
            int raio = (int) Math.round(novo.doubleValue());
            if (!campoRaio.getText().equals(Integer.toString(raio))) {
                campoRaio.setText(Integer.toString(raio));
            }
            atualizarRaioSelecionado(raio);
        });
        campoRaio.textProperty().addListener((observable, anterior, novo) -> {
            try {
                int raio = Integer.parseInt(novo.trim());
                if (raio >= 50 && raio <= 50_000) {
                    sliderRaio.setValue(raio);
                    campoRaio.getStyleClass().remove("input-invalid");
                } else {
                    if (!campoRaio.getStyleClass().contains("input-invalid")) {
                        campoRaio.getStyleClass().add("input-invalid");
                    }
                }
            } catch (NumberFormatException e) {
                if (!campoRaio.getStyleClass().contains("input-invalid")) {
                    campoRaio.getStyleClass().add("input-invalid");
                }
            }
        });
        HBox raioControls = new HBox(8, campoRaio, new Label("m"));
        raioControls.setAlignment(Pos.CENTER_LEFT);
        VBox risco = card("Marcador de Risco",
                new Label("Local / descrição curta"), campoLocal,
                new Label("Tipo de risco"), campoTipoRisco,
                new Label("Previsibilidade"), campoPrevisibilidade,
                criarLegendaPrevisibilidade(),
                new Label("Raio de abrangência"), raioControls, sliderRaio);

        seletorEstiloMarcador.getItems().addAll(
                "Simbologia Tática", "Circle", "Icon", "DOM Overlay");
        seletorEstiloMarcador.getSelectionModel().selectFirst();
        seletorEstiloMarcador.setMaxWidth(Double.MAX_VALUE);
        seletorEstiloMarcador.setOnAction(event -> {
            String[] ids = { "tactical", "circle", "icon", "overlay" };
            int index = seletorEstiloMarcador.getSelectionModel().getSelectedIndex();
            if (index >= 0) {
                mapaTatico.selecionarMetodoMarcador(ids[index]);
            }
        });
        VBox camadas = card("Estilo de marcador", seletorEstiloMarcador);

        Button limpar = new Button("Limpar marcadores");
        limpar.getStyleClass().add("button-secondary");
        limpar.setMaxWidth(Double.MAX_VALUE);
        limpar.setOnAction(event -> limparMarcadores());
        Button verHistorico = new Button("Ver histórico da região");
        verHistorico.setMaxWidth(Double.MAX_VALUE);
        verHistorico.setOnAction(event -> abrirJanelaHistorico());
        VBox inspecao = card("Inspeção", rotuloUltimoClique, rotuloMarcadores,
                rotuloEventosAnteriores, verHistorico, limpar);

        marcarAoClicar.setTooltip(new Tooltip(
                "Quando ligado, cada clique em uma área vazia cria um marcador com os campos atuais."));
        VBox painel = new VBox(12, navegacao, risco, marcarAoClicar, camadas, inspecao);
        painel.setPadding(new Insets(14));
        painel.setPrefWidth(330);
        painel.setMinWidth(300);
        painel.getStyleClass().add("sidebar");
        return painel;
    }

    private HBox criarBarraStatus() {
        rotuloStatus.getStyleClass().add("muted");
        rotuloErros.getStyleClass().add("tabular");
        HBox.setHgrow(rotuloStatus, Priority.ALWAYS);
        HBox barra = new HBox(12, rotuloStatus, rotuloErros);
        barra.setAlignment(Pos.CENTER_LEFT);
        barra.setPadding(new Insets(0, 16, 0, 18));
        barra.setPrefHeight(30);
        barra.setMinHeight(30);
        barra.getStyleClass().add("status-bar");
        return barra;
    }

    private static VBox card(String titulo, javafx.scene.Node... conteudo) {
        Label rotulo = new Label(titulo);
        rotulo.getStyleClass().add("card-title");
        VBox card = new VBox(10);
        card.getChildren().add(rotulo);
        card.getChildren().addAll(conteudo);
        card.getStyleClass().add("cockpit-card");
        return card;
    }

    private HBox criarLegendaPrevisibilidade() {
        HBox legenda = new HBox(5);
        for (NivelPrevisibilidade nivel : NivelPrevisibilidade.values()) {
            Label item = new Label(nivel.rotuloCurto());
            item.getStyleClass().addAll("legend-chip", "legend-" + nivel.name().toLowerCase(Locale.ROOT));
            item.setTooltip(new Tooltip(nivel.toString()));
            legenda.getChildren().add(item);
        }
        return legenda;
    }

    private void navegarPara(double latitude, double longitude, double zoom) {
        campoLat.setText(Double.toString(latitude));
        campoLng.setText(Double.toString(longitude));
        campoZoom.setText(Double.toString(zoom));
        irPara();
    }

    private void irPara() {
        try {
            double latitude = lerNumero(campoLat.getText(), -90, 90, "latitude");
            double longitude = lerNumero(campoLng.getText(), -180, 180, "longitude");
            double zoom = lerNumero(campoZoom.getText(), 1, 19, "zoom");
            mapaTatico.irPara(latitude, longitude, zoom);
        } catch (RuntimeException e) {
            rotuloEstadoMapa.setText("Navegação: " + e.getMessage());
        }
        atualizarBarraEstado();
    }

    private void adicionarMarcador() {
        try {
            double latitude = lerNumero(campoLat.getText(), -90, 90, "latitude");
            double longitude = lerNumero(campoLng.getText(), -180, 180, "longitude");
            int raio = (int) lerNumero(campoRaio.getText(), 50, 50_000, "raio");
            String local = normalizarLocal(campoLocal.getText(), latitude, longitude);
            TipoRisco tipo = campoTipoRisco.getValue();
            NivelPrevisibilidade previsibilidade = campoPrevisibilidade.getValue();
            if (tipo == null || previsibilidade == null) {
                throw new IllegalArgumentException("Tipo e previsibilidade são obrigatórios");
            }
            String[] estilos = { "tactical", "circle", "icon", "overlay" };
            int indiceEstilo = seletorEstiloMarcador.getSelectionModel().getSelectedIndex();
            if (indiceEstilo < 0 || indiceEstilo >= estilos.length) {
                throw new IllegalArgumentException("Estilo de marcador inválido");
            }
            marcadorSelecionadoId = mapaTatico.adicionarMarcador(
                    latitude, longitude, local, tipo, previsibilidade, raio,
                    estilos[indiceEstilo]);
            Instant agora = Instant.now();
            RepositorioHistoricoRegional.EventoRegional evento =
                    new RepositorioHistoricoRegional.EventoRegional(
                    idSessao(marcadorSelecionadoId), agora, local, tipo, previsibilidade,
                    latitude, longitude, raio);
            eventosMarcadoresSessao.put(marcadorSelecionadoId, evento);
            repositorioHistorico.registrar(evento);
            atualizarContagemMarcadores();
            consultarHistorico(latitude, longitude, raio, idSessao(marcadorSelecionadoId), true);
        } catch (RuntimeException e) {
            rotuloEstadoMapa.setText("Marcador: " + e.getMessage());
        }
        atualizarBarraEstado();
    }

    private void limparMarcadores() {
        if (mapaTatico.limparMarcadores() != 0) {
            rotuloEstadoMapa.setText("Não foi possível limpar os marcadores no mapa");
            atualizarBarraEstado();
            return;
        }
        eventosMarcadoresSessao.values().forEach(evento -> repositorioHistorico.remover(evento.id()));
        eventosMarcadoresSessao.clear();
        marcadorSelecionadoId = null;
        rotuloUltimoClique.setText("Nenhum clique registrado");
        rotuloEventosAnteriores.setText("Nenhuma consulta regional");
        idConsultaExclusao = null;
        latitudeConsulta = 0;
        longitudeConsulta = 0;
        if (textoHistorico != null) {
            textoHistorico.setText("Clique no mapa ou selecione um marcador para consultar o raio.");
        }
        atualizarContagemMarcadores();
        atualizarBarraEstado();
    }

    private void atualizarRaioSelecionado(int raio) {
        if (raio < 50 || raio > 50_000) { return; }
        raioConsulta = raio;
        if (marcadorSelecionadoId == null) {
            mapaTatico.definirRaioPadrao(raio);
            return;
        }
        mapaTatico.atualizarRaioMarcador(marcadorSelecionadoId, raio);
        RepositorioHistoricoRegional.EventoRegional evento =
                eventosMarcadoresSessao.get(marcadorSelecionadoId);
        if (evento != null) {
            RepositorioHistoricoRegional.EventoRegional atualizado =
                    new RepositorioHistoricoRegional.EventoRegional(evento.id(), evento.dataHora(),
                            evento.local(), evento.tipoRisco(), evento.previsibilidade(),
                            evento.latitude(), evento.longitude(), raio);
            eventosMarcadoresSessao.put(marcadorSelecionadoId, atualizado);
            repositorioHistorico.registrar(atualizado);
        }
        consultarHistorico(latitudeConsulta, longitudeConsulta, raioConsulta,
                idSessao(marcadorSelecionadoId), false);
    }

    private void consultarHistorico(
            double latitude, double longitude, double raio, String excluirId, boolean abrirSeEncontrar) {
        latitudeConsulta = latitude;
        longitudeConsulta = longitude;
        raioConsulta = raio;
        idConsultaExclusao = excluirId;
        List<RepositorioHistoricoRegional.OcorrenciaRegional> ocorrencias =
                repositorioHistorico.buscar(latitude, longitude, raio, excluirId);
        rotuloEventosAnteriores.setText(ocorrencias.size()
                + " evento(s) anterior(es) neste raio");
        StringBuilder texto = new StringBuilder();
        for (RepositorioHistoricoRegional.OcorrenciaRegional ocorrencia : ocorrencias) {
            RepositorioHistoricoRegional.EventoRegional evento = ocorrencia.evento();
            texto.append(formatoDataHistorico.format(evento.dataHora()))
                    .append("  •  ").append(evento.local()).append('\n')
                    .append(evento.tipoRisco()).append("  •  ").append(evento.previsibilidade()).append('\n')
                    .append("Raio do registro: ").append(formatarMetros(evento.raioMetros()))
                    .append("  •  Distância: ").append(formatarMetros(ocorrencia.distanciaMetros()))
                    .append("\n\n");
        }
        if (texto.isEmpty()) {
            texto.append("Nenhum registro anterior neste raio.\n")
                    .append(String.format(Locale.ROOT, "Consulta: %.6f, %.6f • raio %s",
                            latitude, longitude, formatarMetros(raio)));
        }
        if (textoHistorico != null) {
            textoHistorico.setText(texto.toString());
            if (janelaHistorico.isShowing()) {
                janelaHistorico.toFront();
            }
        }
        if (abrirSeEncontrar && !ocorrencias.isEmpty()) {
            abrirJanelaHistorico();
        }
    }

    private void criarJanelaHistorico() {
        janelaHistorico = new Stage();
        janelaHistorico.initOwner(palco);
        janelaHistorico.initModality(Modality.NONE);
        janelaHistorico.setTitle("Histórico Regional");
        Label titulo = new Label("Histórico Regional");
        titulo.getStyleClass().add("card-title");
        textoHistorico = new TextArea("Clique no mapa ou selecione um marcador para consultar o raio.");
        textoHistorico.setEditable(false);
        textoHistorico.setWrapText(true);
        textoHistorico.getStyleClass().add("history-text");
        Button fechar = new Button("Fechar");
        fechar.setOnAction(event -> janelaHistorico.hide());
        VBox conteudo = new VBox(10, titulo, textoHistorico, fechar);
        conteudo.getStyleClass().add("history-window");
        VBox.setVgrow(textoHistorico, Priority.ALWAYS);
        Scene cena = new Scene(conteudo, 460, 360);
        janelaHistorico.setScene(cena);
        TemaKataphyge.aplicar(janelaHistorico);
        janelaHistorico.setMinWidth(400);
        janelaHistorico.setMinHeight(300);
    }

    private void abrirJanelaHistorico() {
        if (janelaHistorico == null) { criarJanelaHistorico(); }
        consultarHistorico(latitudeConsulta, longitudeConsulta, raioConsulta, idConsultaExclusao, false);
        janelaHistorico.show();
        janelaHistorico.toFront();
    }

    private void atualizarContagemMarcadores() {
        rotuloMarcadores.setText(mapaTatico.contagemMarcadores() + " marcadores");
    }

    private static String idSessao(long id) {
        return "sessao:" + id;
    }

    private static String formatarMetros(double metros) {
        return metros >= 1000
                ? String.format(Locale.ROOT, "%.2f km", metros / 1000)
                : String.format(Locale.ROOT, "%.0f m", metros);
    }

    private static String normalizarLocal(String texto, double latitude, double longitude) {
        String local = texto == null ? "" : texto.strip().replaceAll("\\s+", " ");
        if (local.length() > 80) {
            throw new IllegalArgumentException("Local deve ter no máximo 80 caracteres");
        }
        for (int i = 0; i < local.length(); i++) {
            if (Character.isISOControl(local.charAt(i))) {
                throw new IllegalArgumentException("Local contém caractere de controle");
            }
        }
        if (!local.isEmpty()) { return local; }
        if (Math.abs(latitude + 23.55) < 0.08 && Math.abs(longitude + 46.63) < 0.08) { return "São Paulo"; }
        if (Math.abs(latitude + 8.05) < 0.08 && Math.abs(longitude + 34.88) < 0.08) { return "Recife"; }
        return "Área consultada";
    }

    private void atualizarBarraEstado() {
        rotuloStatus.setText("Servidor local: 127.0.0.1  •  CSP ativa  •  " + rotuloEstadoMapa.getText());
    }

    private static double lerNumero(String texto, double minimo, double maximo, String nome) {
        double valor;
        try {
            valor = Double.parseDouble(texto.trim().replace(',', '.'));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(nome + " inválida");
        }
        if (!Double.isFinite(valor) || valor < minimo || valor > maximo) {
            throw new IllegalArgumentException(nome + " fora do intervalo [" + minimo + ", " + maximo + "]");
        }
        return valor;
    }

    private ComponenteMapaTatico.Ouvinte criarOuvinteMapa() {
        return new ComponenteMapaTatico.Ouvinte() {
            @Override
            public void aoWebGl(boolean webgl, boolean webgl2, String renderer) {
                rotuloEstadoMapa.setText("Canvas 2D ativo • WebGL "
                        + (webgl ? "disponível" : "indisponível"));
                atualizarBarraEstado();
            }

            @Override
            public void aoEstado(String texto) {
                rotuloEstadoMapa.setText(texto);
                atualizarBarraEstado();
            }

            @Override
            public void aoClique(double latitude, double longitude, double raioMetros, String idMarcador) {
                rotuloUltimoClique.setText(String.format(Locale.ROOT, "%.6f, %.6f", latitude, longitude));
                campoLat.setText(Double.toString(latitude));
                campoLng.setText(Double.toString(longitude));
                if (idMarcador == null) {
                    marcadorSelecionadoId = null;
                }
                if (marcarAoClicar.isSelected() && idMarcador == null) {
                    adicionarMarcador();
                    return;
                }
                String excluir = idMarcador == null ? null : idSessao(Long.parseLong(idMarcador));
                double raioAtual;
                try {
                    raioAtual = lerNumero(campoRaio.getText(), 50, 50_000, "raio");
                } catch (RuntimeException e) {
                    raioAtual = raioMetros;
                }
                consultarHistorico(latitude, longitude, idMarcador == null ? raioAtual : raioMetros,
                        excluir, true);
            }

            @Override
            public void aoCursor(double latitude, double longitude, double zoom) {
                coordenadaCursor.setText(String.format(Locale.ROOT,
                        "Lat %.5f  /  Lng %.5f  /  Zoom %.1f", latitude, longitude, zoom));
            }

            @Override
            public void aoErroJavaScript(int quantidade) {
                rotuloErros.setText("Erros JS: " + quantidade);
            }

            @Override
            public void aoMarcadorSelecionado(long id, String local, TipoRisco tipoRisco,
                    NivelPrevisibilidade previsibilidade,
                    double raioMetros, double latitude, double longitude) {
                marcadorSelecionadoId = id;
                campoLocal.setText(local);
                campoTipoRisco.getSelectionModel().select(tipoRisco);
                campoPrevisibilidade.getSelectionModel().select(previsibilidade);
                campoLat.setText(Double.toString(latitude));
                campoLng.setText(Double.toString(longitude));
                campoRaio.setText(Integer.toString((int) Math.round(raioMetros)));
                sliderRaio.setValue(raioMetros);
                atualizarContagemMarcadores();
                consultarHistorico(latitude, longitude, raioMetros, idSessao(id), true);
            }
        };
    }

    public static void main(String[] args) {
        launch(args);
    }
}
