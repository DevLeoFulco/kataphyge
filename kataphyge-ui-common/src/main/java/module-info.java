module org.kataphyge.ui {
    requires org.kataphyge.core;
    requires javafx.controls;
    requires javafx.web;
    requires atlantafx.base;
    // Usado exclusivamente pelo servidor local 127.0.0.1 do mapa.
    requires jdk.httpserver;
    requires jdk.jsobject;

    exports org.kataphyge.ui.mapa;

    // O JavaFX instancia a Application por reflexão e o WebView invoca a ponte por reflexão.
    opens org.kataphyge.ui.poc to javafx.graphics, javafx.web;
}