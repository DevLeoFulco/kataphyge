package org.kataphyge.arch;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.AccessibleObject;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.MulticastSocket;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.net.URLConnection;
import java.nio.channels.AsynchronousServerSocketChannel;
import java.nio.channels.AsynchronousSocketChannel;
import java.nio.channels.DatagramChannel;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.util.List;
import java.util.Set;

/**
 * Regras de isolamento (ADR 0002, Decisões 1 e 6) comuns a Tsaphah e Binah.
 * Cada campo @ArchTest vira um teste quando incluído por ArchTests.in(...).
 */
public final class RegrasComuns {

    private RegrasComuns() {
    }

    // ---------- Egress de rede ----------

    @ArchTest
    public static final ArchRule SEM_HTTP_CLIENT = noClasses().should()
            .dependOnClassesThat().resideInAPackage("java.net.http..")
            .because("Somente o core/Gadar podem falar HTTP (ADR 0002, Camada 2)");

    @ArchTest
    public static final ArchRule SEM_SOCKETS_DIRETOS = noClasses().should()
            .dependOnClassesThat().belongToAnyOf(
                    Socket.class, ServerSocket.class, DatagramSocket.class, MulticastSocket.class)
            .because("Sockets diretos burlam o cliente controlado do core");

    @ArchTest
    public static final ArchRule SEM_TLS_DIRETO = noClasses().should()
            .dependOnClassesThat().resideInAPackage("javax.net..")
            .because("TLS é responsabilidade do transporte do core");

    @ArchTest
    public static final ArchRule SEM_URL_CONNECTION = noClasses().should()
            .dependOnClassesThat().belongToAnyOf(URLConnection.class, HttpURLConnection.class)
            .because("URLConnection é um cliente de rede paralelo");

    @ArchTest
    public static final ArchRule SEM_ABERTURA_DE_URL = noClasses().should()
            .callMethodWhere(chamada(URL.class, "openConnection", "openStream"))
            .because("URL.openConnection/openStream abrem conexões de rede");

    @ArchTest
    public static final ArchRule SEM_NIO_DE_REDE = noClasses().should()
            .dependOnClassesThat().belongToAnyOf(
                    SocketChannel.class, ServerSocketChannel.class, DatagramChannel.class,
                    AsynchronousSocketChannel.class, AsynchronousServerSocketChannel.class)
            .because("Canais NIO de rede burlam o cliente controlado (FileChannel continua permitido)");

    // ---------- Processos externos ----------

    @ArchTest
    public static final ArchRule SEM_PROCESS_BUILDER = noClasses().should()
            .dependOnClassesThat().belongToAnyOf(ProcessBuilder.class)
            .because("Chamar curl/outros programas seria um egress escondido");

    @ArchTest
    public static final ArchRule SEM_RUNTIME_EXEC = noClasses().should()
            .callMethodWhere(chamada(Runtime.class, "exec"))
            .because("Runtime.exec é equivalente a ProcessBuilder");

    // ---------- Reflexão (refino da Decisão 6) ----------
    // Permitido: reflexão de leitura e a feita pelo JavaFX/JUnit dentro do próprio módulo.
    // Proibido: violar encapsulamento ou alcançar classes de outros módulos por nome.

    @ArchTest
    public static final ArchRule SEM_SET_ACCESSIBLE = noClasses().should()
            .callMethodWhere(chamada(AccessibleObject.class, "setAccessible", "trySetAccessible"))
            .because("setAccessible quebra o encapsulamento do JPMS");

    @ArchTest
    public static final ArchRule SEM_MANIPULAR_MODULOS = noClasses().should()
            .callMethodWhere(chamada(Module.class, "addOpens", "addExports", "addReads"))
            .because("Abrir módulos em tempo de execução anula o isolamento");

    @ArchTest
    public static final ArchRule SEM_PRIVATE_LOOKUP = noClasses().should()
            .callMethodWhere(chamada(MethodHandles.class, "privateLookupIn"))
            .because("privateLookupIn acessa membros privados de outros módulos");

    @ArchTest
    public static final ArchRule SEM_CARREGAR_CLASSE_POR_NOME = noClasses().should()
            .callMethodWhere(chamada(Class.class, "forName")
                    .or(chamada(ClassLoader.class, "loadClass")))
            .because("Carregar por nome é a forma de alcançar core/Gadar sem referência estática");

    // ---------- Dependências entre módulos Kataphyge ----------

    @ArchTest
    public static final ArchRule SEM_GADAR = semPacote("org.kataphyge.gadar..",
            "Apenas o Gadar pode conter conectores externos; os demais não o referenciam");

    @ArchTest
    public static final ArchRule SOMENTE_API_DO_CORE = noClasses().should()
            .dependOnClassesThat(resideInAPackage("org.kataphyge.core..")
                    .and(not(resideInAPackage("org.kataphyge.core.api.."))))
            .because("Os apps só podem usar o pacote exportado pelo core (api)");

    // ---------- Utilitários ----------

    /** Regra "nenhuma classe depende deste pacote". */
    public static ArchRule semPacote(String pacote, String motivo) {
        return noClasses().should().dependOnClassesThat().resideInAPackage(pacote).because(motivo);
    }

    /** Todas as regras comuns, para o teste de "falso positivo". */
    public static List<ArchRule> todas() {
        return List.of(SEM_HTTP_CLIENT, SEM_SOCKETS_DIRETOS, SEM_TLS_DIRETO, SEM_URL_CONNECTION,
                SEM_ABERTURA_DE_URL, SEM_NIO_DE_REDE, SEM_PROCESS_BUILDER, SEM_RUNTIME_EXEC,
                SEM_SET_ACCESSIBLE, SEM_MANIPULAR_MODULOS, SEM_PRIVATE_LOOKUP,
                SEM_CARREGAR_CLASSE_POR_NOME, SEM_GADAR, SOMENTE_API_DO_CORE);
    }

    /** Predicado: "chama um destes métodos em um tipo atribuível a {@code dono}". */
    private static DescribedPredicate<JavaMethodCall> chamada(Class<?> dono, String... nomes) {
        Set<String> alvo = Set.of(nomes);
        return DescribedPredicate.describe(
                "chama " + dono.getSimpleName() + "." + String.join("|", nomes),
                call -> alvo.contains(call.getTarget().getName())
                        && call.getTargetOwner().isAssignableTo(dono));
    }
}