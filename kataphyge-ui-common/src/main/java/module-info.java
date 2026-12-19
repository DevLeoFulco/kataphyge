module org.kataphyge.ui {
    requires org.kataphyge.core;
    requires javafx.controls;
    requires javafx.web;
    // Usado exclusivamente pelo servidor local 127.0.0.1 do mapa (Passo 4).
    requires jdk.httpserver;
}