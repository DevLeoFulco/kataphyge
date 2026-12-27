module org.kataphyge.core {
    requires java.net.http;

    exports org.kataphyge.core.api;

    uses org.kataphyge.core.api.ProvedorDeTilesPublicos;
    provides org.kataphyge.core.api.ProvedorDeTilesPublicos
            with org.kataphyge.core.rede.ProvedorDeTilesOsm;
}