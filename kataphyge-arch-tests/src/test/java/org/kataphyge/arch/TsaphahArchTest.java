package org.kataphyge.arch;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.junit.ArchTests;
import com.tngtech.archunit.lang.ArchRule;

@AnalyzeClasses(packages = "org.kataphyge.tsaphah",
        importOptions = ImportOption.DoNotIncludeTests.class)
public class TsaphahArchTest {

    @ArchTest
    public static final ArchTests regrasComuns = ArchTests.in(RegrasComuns.class);

    @ArchTest
    public static final ArchRule semBinah = RegrasComuns.semPacote("org.kataphyge.binah..",
            "Tsaphah não depende do Binah; a integração é só pela malha (ADR 0001)");
}