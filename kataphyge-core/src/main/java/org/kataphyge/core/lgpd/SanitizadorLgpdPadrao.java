package org.kataphyge.core.lgpd;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import org.kataphyge.core.api.CelulaFluxoAgregada;
import org.kataphyge.core.api.ObservacaoFluxoBruta;
import org.kataphyge.core.api.ParametrosAnonimizacao;
import org.kataphyge.core.api.SanitizadorLgpd;

public final class SanitizadorLgpdPadrao implements SanitizadorLgpd {

    private static final double METROS_POR_GRAU_LATITUDE = 110_574.0;
    private static final double METROS_POR_GRAU_LONGITUDE = 111_320.0;
    private static final Pattern CAMPO_VALIDO = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,63}");
    private static final Pattern CPF = Pattern.compile(
            "(?<!\\d)(?:\\d{3}\\.\\d{3}\\.\\d{3}-\\d{2}|\\d{11})(?!\\d)");
    private static final Pattern EMAIL = Pattern.compile(
            "(?i)(?<![A-Z0-9._%+-])[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}(?![A-Z0-9.-])");
    private static final Pattern TELEFONE = Pattern.compile(
            "(?<!\\d)(?:\\+?55\\s*)?(?:\\(?\\d{2}\\)?\\s*)?(?:9?\\d{4})[-\\s]?\\d{4}(?!\\d)");

    @Override
    public List<CelulaFluxoAgregada> agregarFluxos(
            List<ObservacaoFluxoBruta> observacoes, ParametrosAnonimizacao parametros) {
        Objects.requireNonNull(observacoes, "observacoes");
        Objects.requireNonNull(parametros, "parametros");
        Map<ChaveCelula, Integer> contagens = new HashMap<>();
        for (ObservacaoFluxoBruta observacao : observacoes) {
            Objects.requireNonNull(observacao, "observacao");
            long faixaLatitude = faixa(
                    (observacao.latitude() + 90.0) * METROS_POR_GRAU_LATITUDE,
                    parametros.tamanhoCelulaMetros());
            double centroLatitude = -90.0
                    + ((faixaLatitude + 0.5) * parametros.tamanhoCelulaMetros()
                    / METROS_POR_GRAU_LATITUDE);
            centroLatitude = Math.max(-90.0, Math.min(90.0, centroLatitude));
            double escalaLongitude = METROS_POR_GRAU_LONGITUDE
                    * Math.max(1.0e-6, Math.cos(Math.toRadians(centroLatitude)));
            long faixaLongitude = faixa(
                    (observacao.longitude() + 180.0) * escalaLongitude,
                    parametros.tamanhoCelulaMetros());
            long inicioJanela = Math.multiplyExact(
                    Math.floorDiv(observacao.ocorridoEm().getEpochSecond(), parametros.janelaSegundos()),
                    parametros.janelaSegundos());
            ChaveCelula chave = new ChaveCelula(faixaLatitude, faixaLongitude, inicioJanela);
            contagens.merge(chave, 1, Math::addExact);
        }

        ArrayList<CelulaFluxoAgregada> resultado = new ArrayList<>();
        contagens.forEach((chave, contagem) -> {
            if (contagem < parametros.limiarK()) {
                return;
            }
            double centroLatitude = -90.0
                    + ((chave.faixaLatitude() + 0.5) * parametros.tamanhoCelulaMetros()
                    / METROS_POR_GRAU_LATITUDE);
            centroLatitude = Math.max(-90.0, Math.min(90.0, centroLatitude));
            double escalaLongitude = METROS_POR_GRAU_LONGITUDE
                    * Math.max(1.0e-6, Math.cos(Math.toRadians(centroLatitude)));
            double centroLongitude = -180.0
                    + ((chave.faixaLongitude() + 0.5) * parametros.tamanhoCelulaMetros()
                    / escalaLongitude);
            centroLongitude = normalizarLongitude(centroLongitude);
            Instant inicio = Instant.ofEpochSecond(chave.inicioJanela());
            Instant fim = inicio.plusSeconds(parametros.janelaSegundos());
            resultado.add(new CelulaFluxoAgregada(centroLatitude, centroLongitude,
                    parametros.tamanhoCelulaMetros(), inicio, fim, contagem, parametros.limiarK()));
        });
        resultado.sort(Comparator.comparing(CelulaFluxoAgregada::inicioJanela)
                .thenComparingDouble(CelulaFluxoAgregada::latitude)
                .thenComparingDouble(CelulaFluxoAgregada::longitude));
        return List.copyOf(resultado);
    }

    @Override
    public String sanitizarTexto(String texto) {
        Objects.requireNonNull(texto, "texto");
        if (texto.length() > 2_000) {
            throw new IllegalArgumentException("Texto excede o limite permitido");
        }
        if (texto.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Texto contém caracteres de controle");
        }
        if (CPF.matcher(texto).find() || EMAIL.matcher(texto).find() || TELEFONE.matcher(texto).find()) {
            throw new IllegalArgumentException("Texto contém um padrão evidente de dado pessoal");
        }
        return texto.strip();
    }

    @Override
    public Map<String, String> sanitizarCampos(Map<String, String> campos, Set<String> camposPermitidos) {
        Objects.requireNonNull(campos, "campos");
        Objects.requireNonNull(camposPermitidos, "camposPermitidos");
        for (String campo : camposPermitidos) {
            if (campo == null || !CAMPO_VALIDO.matcher(campo).matches()) {
                throw new IllegalArgumentException("Nome de campo inválido na allowlist");
            }
        }
        if (!camposPermitidos.containsAll(campos.keySet())) {
            throw new IllegalArgumentException("A resposta contém campos fora da allowlist");
        }
        Map<String, String> resultado = new java.util.TreeMap<>();
        campos.forEach((campo, valor) -> {
            if (campo == null || !CAMPO_VALIDO.matcher(campo).matches()) {
                throw new IllegalArgumentException("Nome de campo inválido");
            }
            resultado.put(campo, sanitizarTexto(valor));
        });
        return java.util.Collections.unmodifiableMap(resultado);
    }

    private static long faixa(double coordenada, double tamanhoCelula) {
        return (long) Math.floor(coordenada / tamanhoCelula);
    }

    private static double normalizarLongitude(double longitude) {
        double normalizada = ((longitude + 180.0) % 360.0 + 360.0) % 360.0 - 180.0;
        return normalizada == -180.0 && longitude > 0 ? 180.0 : normalizada;
    }

    private record ChaveCelula(long faixaLatitude, long faixaLongitude, long inicioJanela) { }
}
