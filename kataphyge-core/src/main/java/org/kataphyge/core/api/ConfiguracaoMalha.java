package org.kataphyge.core.api;

import java.net.InetAddress;
import java.net.UnknownHostException;

/** Configuração do listener HTTPS; portas zero e seguinte são alocadas em conjunto. */
public record ConfiguracaoMalha(String hostEscuta, int porta, boolean permitirLan) {

    public ConfiguracaoMalha {
        if (hostEscuta == null || hostEscuta.isBlank() || hostEscuta.length() > 253
                || hostEscuta.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("hostEscuta inválido");
        }
        if (porta < 0 || porta > 65_534) {
            throw new IllegalArgumentException("porta deve estar entre 0 e 65534");
        }
        if (!permitirLan && !ehLoopback(hostEscuta)) {
            throw new IllegalArgumentException("Bind fora de loopback exige permitirLan=true");
        }
    }

    public ConfiguracaoMalha(int porta) {
        this("127.0.0.1", porta, false);
    }

    public ConfiguracaoMalha() {
        this("127.0.0.1", 0, false);
    }

    public ConfiguracaoMalha(int porta, boolean permitirLan) {
        this("127.0.0.1", porta, permitirLan);
    }

    private static boolean ehLoopback(String host) {
        String endereco = host;
        if (endereco.startsWith("[") && endereco.endsWith("]")) {
            endereco = endereco.substring(1, endereco.length() - 1);
        }
        if ("localhost".equalsIgnoreCase(endereco)) {
            return true;
        }
        if (endereco.matches("\\d{1,3}(?:\\.\\d{1,3}){3}")) {
            String[] octetos = endereco.split("\\.");
            try {
                for (String octeto : octetos) {
                    if (octeto.length() > 1 && octeto.startsWith("0")) {
                        return false;
                    }
                    if (Integer.parseInt(octeto) > 255) {
                        return false;
                    }
                }
                return Integer.parseInt(octetos[0]) == 127;
            } catch (NumberFormatException e) {
                return false;
            }
        }
        if (!endereco.contains(":")) {
            return false;
        }
        try {
            return InetAddress.getByName(endereco).isLoopbackAddress();
        } catch (UnknownHostException e) {
            return false;
        }
    }
}
