package org.kataphyge.arch;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Uma regra que nunca falha não protege nada. Aqui cada regra é testada contra um
 * código violador compilado na hora; o teste só passa se a regra o detectar.
 */
class RegrasDetectamViolacoesTest {

    static Stream<Arguments> violacoes() {
        return Stream.of(
                caso("java.net.http", RegrasComuns.SEM_HTTP_CLIENT,
                        classe("void m() { java.net.http.HttpClient.newHttpClient(); }")),
                caso("Socket", RegrasComuns.SEM_SOCKETS_DIRETOS,
                        classe("void m() { new java.net.Socket(); }")),
                caso("javax.net", RegrasComuns.SEM_TLS_DIRETO,
                        classe("void m() throws Exception { javax.net.ssl.SSLContext.getDefault(); }")),
                caso("HttpURLConnection", RegrasComuns.SEM_URL_CONNECTION,
                        classe("void m(java.net.HttpURLConnection c) { }")),
                caso("URL.openConnection", RegrasComuns.SEM_ABERTURA_DE_URL,
                        classe("void m() throws Exception { new java.net.URI(\"x\").toURL().openConnection(); }")),
                caso("SocketChannel", RegrasComuns.SEM_NIO_DE_REDE,
                        classe("void m() throws Exception { java.nio.channels.SocketChannel.open(); }")),
                caso("ProcessBuilder", RegrasComuns.SEM_PROCESS_BUILDER,
                        classe("void m() { new ProcessBuilder(\"x\"); }")),
                caso("Runtime.exec", RegrasComuns.SEM_RUNTIME_EXEC,
                        classe("void m() throws Exception { Runtime.getRuntime().exec(\"x\"); }")),
                caso("setAccessible", RegrasComuns.SEM_SET_ACCESSIBLE,
                        classe("void m() throws Exception { String.class.getDeclaredField(\"value\").setAccessible(true); }")),
                caso("Module.addOpens", RegrasComuns.SEM_MANIPULAR_MODULOS,
                        classe("void m() { Module mod = F.class.getModule(); mod.addOpens(\"a\", mod); }")),
                caso("privateLookupIn", RegrasComuns.SEM_PRIVATE_LOOKUP,
                        classe("void m() throws Exception { java.lang.invoke.MethodHandles.privateLookupIn("
                                + "String.class, java.lang.invoke.MethodHandles.lookup()); }")),
                caso("Class.forName", RegrasComuns.SEM_CARREGAR_CLASSE_POR_NOME,
                        classe("void m() throws Exception { Class.forName(\"x\"); }")),
                caso("ClassLoader.loadClass", RegrasComuns.SEM_CARREGAR_CLASSE_POR_NOME,
                        classe("void m() throws Exception { "
                                + "Thread.currentThread().getContextClassLoader().loadClass(\"x\"); }")),
                caso("pacote do Gadar", RegrasComuns.SEM_GADAR, Map.of(
                        "org/kataphyge/gadar/Interno.java",
                        "package org.kataphyge.gadar; public class Interno { }",
                        "fixture/F.java",
                        "package fixture; public class F { org.kataphyge.gadar.Interno x; }")),
                caso("pacote do app irmão", RegrasComuns.semPacote("org.kataphyge.binah..", "irmão"), Map.of(
                        "org/kataphyge/binah/Irmao.java",
                        "package org.kataphyge.binah; public class Irmao { }",
                        "fixture/F.java",
                        "package fixture; public class F { org.kataphyge.binah.Irmao x; }")),
                caso("interno do core", RegrasComuns.SOMENTE_API_DO_CORE, Map.of(
                        "org/kataphyge/core/interno/Segredo.java",
                        "package org.kataphyge.core.interno; public class Segredo { }",
                        "fixture/F.java",
                        "package fixture; public class F { org.kataphyge.core.interno.Segredo x; }"))
        );
    }

    @ParameterizedTest(name = "detecta: {0}")
    @MethodSource("violacoes")
    void regraDetectaViolacao(String nome, ArchRule regra, Map<String, String> fontes,
                              @TempDir Path dir) throws IOException {
        JavaClasses classes = compilarEImportar(dir, fontes);
        assertThrows(AssertionError.class, () -> regra.check(classes),
                "A regra deveria ter detectado: " + nome);
    }

    @Test
    void codigoLegitimoNaoGeraFalsoPositivo(@TempDir Path dir) throws IOException {
        JavaClasses limpo = compilarEImportar(dir, classe(
                "Object m() { return java.util.List.of("
                        + "F.class.getDeclaredMethods(), java.nio.channels.FileChannel.class); }"));
        for (ArchRule regra : RegrasComuns.todas()) {
            assertDoesNotThrow(() -> regra.check(limpo), regra.getDescription());
        }
    }

    // ---------- utilitários ----------

    private static Arguments caso(String nome, ArchRule regra, Map<String, String> fontes) {
        return Arguments.of(nome, regra, fontes);
    }

    private static Map<String, String> classe(String corpo) {
        return Map.of("fixture/F.java", "package fixture; public class F { " + corpo + " }");
    }

    private static JavaClasses compilarEImportar(Path dir, Map<String, String> fontes)
            throws IOException {
        JavaCompiler compilador = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compilador, "É preciso rodar em um JDK (não em um JRE).");

        Path src = Files.createDirectories(dir.resolve("src"));
        Path out = Files.createDirectories(dir.resolve("out"));
        List<File> arquivos = new ArrayList<>();
        for (Map.Entry<String, String> e : fontes.entrySet()) {
            Path arquivo = src.resolve(e.getKey());
            Files.createDirectories(arquivo.getParent());
            Files.writeString(arquivo, e.getValue());
            arquivos.add(arquivo.toFile());
        }

        DiagnosticCollector<JavaFileObject> diagnosticos = new DiagnosticCollector<>();
        try (StandardJavaFileManager fm =
                     compilador.getStandardFileManager(diagnosticos, null, StandardCharsets.UTF_8)) {
            boolean ok = compilador.getTask(null, fm, diagnosticos,
                    List.of("-d", out.toString()), null,
                    fm.getJavaFileObjectsFromFiles(arquivos)).call();
            assertTrue(ok, () -> "O código de teste não compilou: " + diagnosticos.getDiagnostics());
        }
        return new ClassFileImporter().importPath(out);
    }
}