package org.kataphyge.arch;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.junit.ArchTests;
import com.tngtech.archunit.lang.ArchRule;

/** O código do POC (JavaFX + WebView) deve passar nas mesmas regras sem falsos positivos. */
@AnalyzeClasses(packages = "org.kataphyge.ui",
        importOptions = ImportOption.DoNotIncludeTests.class)
public class UiArchTest {

    @ArchTest
    public static final ArchTests regrasComuns = ArchTests.in(RegrasComuns.class);

    @ArchTest
    public static final ArchRule semTsaphah = RegrasComuns.semPacote("org.kataphyge.tsaphah..",
            "A UI compartilhada não pode depender de um app específico");

    @ArchTest
    public static final ArchRule semBinah = RegrasComuns.semPacote("org.kataphyge.binah..",
            "A UI compartilhada não pode depender de um app específico");

    @ArchTest
    public static final ArchRule servidorHttpSoNoPacoteDoMapa = noClasses()
            .that().resideOutsideOfPackage("org.kataphyge.ui.mapa..")
            .should().dependOnClassesThat().resideInAPackage("com.sun.net.httpserver..")
            .because("Só o servidor local do mapa pode escutar em rede (127.0.0.1)");
}
