package org.kataphyge.arch;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.junit.ArchTests;
import com.tngtech.archunit.lang.ArchRule;

@AnalyzeClasses(packages = "org.kataphyge.binah",
        importOptions = ImportOption.DoNotIncludeTests.class)
public class BinahArchTest {

    @ArchTest
    public static final ArchTests regrasComuns = ArchTests.in(RegrasComuns.class);

    @ArchTest
    public static final ArchRule semTsaphah = RegrasComuns.semPacote("org.kataphyge.tsaphah..",
            "Binah não depende do Tsaphah; a integração é só pela malha (ADR 0001)");
}
