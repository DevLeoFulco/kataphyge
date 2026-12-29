package org.kataphyge.ui.componentes;

import java.net.IDN;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.regex.Pattern;
import org.kataphyge.core.api.Papel;

final class ValidacaoPareamento {

    private static final Pattern ROTULO_DNS =
            Pattern.compile("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?");

    private ValidacaoPareamento() {
    }

    static String host(String entrada) {
        if (entrada == null) {
            throw new IllegalArgumentException("Informe o host do peer");
        }
        String host = entrada.strip();
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length() - 1);
        }
        if (host.isEmpty() || host.length() > 253 || host.chars().anyMatch(Character::isWhitespace)
                || host.indexOf('/') >= 0 || host.indexOf('@') >= 0 || host.indexOf('?') >= 0
                || host.indexOf('#') >= 0 || host.indexOf('%') >= 0) {
            throw new IllegalArgumentException("Host inválido");
        }
        if (host.indexOf(':') >= 0) {
            validarIpv6(host);
            return host;
        }
        String ascii;
        try {
            ascii = IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Host inválido", e);
        }
        String semPontoFinal = ascii.endsWith(".")
                ? ascii.substring(0, ascii.length() - 1)
                : ascii;
        if (semPontoFinal.isEmpty() || semPontoFinal.length() > 253) {
            throw new IllegalArgumentException("Host inválido");
        }
        String[] rotulos = semPontoFinal.split("\\.", -1);
        for (String rotulo : rotulos) {
            if (!ROTULO_DNS.matcher(rotulo).matches()) {
                throw new IllegalArgumentException("Host inválido");
            }
        }
        if (pareceIpv4(rotulos)) {
            validarIpv4(rotulos);
        }
        return ascii;
    }

    static int porta(String entrada) {
        if (entrada == null || entrada.isBlank()) {
            throw new IllegalArgumentException("Informe a porta de pareamento");
        }
        try {
            int porta = Integer.parseInt(entrada.strip());
            if (porta < 2 || porta > 65_535) {
                throw new IllegalArgumentException("A porta de pareamento deve estar entre 2 e 65535");
            }
            return porta;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Porta inválida", e);
        }
    }

    static String fingerprint(String entrada) {
        if (entrada == null) {
            throw new IllegalArgumentException("Fingerprint ausente");
        }
        String hex = entrada.replace(":", "").replace("-", "").replace(" ", "")
                .replace("\t", "").toUpperCase(Locale.ROOT);
        if (hex.length() != 64 || !hex.matches("[0-9A-F]{64}")) {
            throw new IllegalArgumentException("Fingerprint SHA-256 inválido");
        }
        StringBuilder agrupado = new StringBuilder(95);
        for (int i = 0; i < hex.length(); i += 2) {
            if (i > 0) {
                agrupado.append(':');
            }
            agrupado.append(hex, i, i + 2);
        }
        return agrupado.toString();
    }

    static Papel papel(String entrada) {
        if (entrada == null || entrada.isBlank()) {
            throw new IllegalArgumentException("Selecione o papel esperado");
        }
        try {
            return Papel.valueOf(entrada.strip());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Papel esperado inválido", e);
        }
    }

    static Papel papel(Papel entrada) {
        if (entrada == null) {
            throw new IllegalArgumentException("Selecione o papel esperado");
        }
        return entrada;
    }

    private static boolean pareceIpv4(String[] rotulos) {
        if (rotulos.length != 4) {
            return false;
        }
        for (String rotulo : rotulos) {
            if (!rotulo.chars().allMatch(Character::isDigit)) {
                return false;
            }
        }
        return true;
    }

    private static void validarIpv4(String[] rotulos) {
        for (String rotulo : rotulos) {
            try {
                if (Integer.parseInt(rotulo) > 255) {
                    throw new IllegalArgumentException("Endereço IPv4 inválido");
                }
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Endereço IPv4 inválido", e);
            }
        }
    }

    private static void validarIpv6(String host) {
        try {
            if (!(InetAddress.getByName(host) instanceof Inet6Address)) {
                throw new IllegalArgumentException("Endereço IPv6 inválido");
            }
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("Endereço IPv6 inválido", e);
        }
    }
}
