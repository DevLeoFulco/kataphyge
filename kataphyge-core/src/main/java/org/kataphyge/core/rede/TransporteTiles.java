package org.kataphyge.core.rede;

import java.io.IOException;
import java.net.InetAddress;

@FunctionalInterface
interface TransporteTiles {
    RespostaTile obter(int zoom, int x, int y) throws IOException;
}

@FunctionalInterface
interface ResolverDns {
    InetAddress[] resolver(String host) throws IOException;
}

record RespostaTile(
        int status,
        String contentType,
        String cacheControl,
        String expires,
        byte[] corpo) {
}
