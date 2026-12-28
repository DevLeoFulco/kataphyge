module org.kataphyge.core {
    requires java.net.http;
    requires jdk.httpserver;
    requires java.sql;
    requires org.locationtech.jts;
    requires com.fasterxml.jackson.databind;
    requires com.fasterxml.jackson.datatype.jsr310;
    requires com.h2database;
    requires org.bouncycastle.provider;
    requires org.bouncycastle.pkix;

    exports org.kataphyge.core.api;
    opens org.kataphyge.core.api to com.fasterxml.jackson.databind;
    opens org.kataphyge.core.eventos to com.fasterxml.jackson.databind;

    uses org.kataphyge.core.api.ProvedorDeTilesPublicos;
    uses org.kataphyge.core.api.SerializadorEventos;
    uses org.kataphyge.core.api.SanitizadorLgpd;
    uses org.kataphyge.core.api.GerenciadorIdentidade;
    uses org.kataphyge.core.api.RepositorioTruststore;
    uses org.kataphyge.core.api.ServicoAuditoria;
    uses org.kataphyge.core.api.RepositorioEventosMalha;
    uses org.kataphyge.core.api.NoMalhaP2P;
    provides org.kataphyge.core.api.ProvedorDeTilesPublicos
            with org.kataphyge.core.rede.ProvedorDeTilesOsm;
    provides org.kataphyge.core.api.SerializadorEventos
            with org.kataphyge.core.eventos.SerializadorEventosJackson;
    provides org.kataphyge.core.api.SanitizadorLgpd
            with org.kataphyge.core.lgpd.SanitizadorLgpdPadrao;
    provides org.kataphyge.core.api.GerenciadorIdentidade
            with org.kataphyge.core.seguranca.GerenciadorIdentidadePkcs12;
    provides org.kataphyge.core.api.RepositorioTruststore
            with org.kataphyge.core.seguranca.RepositorioTruststoreH2;
    provides org.kataphyge.core.api.ServicoAuditoria
            with org.kataphyge.core.auditoria.ServicoAuditoriaH2;
    provides org.kataphyge.core.api.RepositorioEventosMalha
            with org.kataphyge.core.persistencia.RepositorioEventosMalhaH2;
    provides org.kataphyge.core.api.NoMalhaP2P
            with org.kataphyge.core.malha.NoMalhaP2PHttps;
}