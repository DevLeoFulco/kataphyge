module org.kataphyge.ui {
    requires org.kataphyge.core;
    requires javafx.controls;
    requires javafx.web;
    requires atlantafx.base;
    // Usado exclusivamente pelo servidor local 127.0.0.1 do mapa.
    requires jdk.httpserver;
    requires jdk.jsobject;

    exports org.kataphyge.ui.componentes;
    exports org.kataphyge.ui.mapa;

    // O WebView alcança somente a ponte; JavaFX instancia a Application do POC.
    opens org.kataphyge.ui.componentes.interno to javafx.web;
    opens org.kataphyge.ui.poc to javafx.graphics, javafx.web;
}