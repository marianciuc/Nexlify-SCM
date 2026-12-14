package com.marianciuc.nexifly.inventory;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** WS-2: {@code partner} and {@code trade} are leaf packages. Not frozen: any violation fails the build. */
@AnalyzeClasses(packages = ArchitectureTest.BASE, importOptions = ImportOption.DoNotIncludeTests.class)
class LeafPackagesArchTest {

    private static final String PARTNER = ArchitectureTest.BASE + ".partner..";
    private static final String TRADE = ArchitectureTest.BASE + ".trade..";

    @ArchTest
    static final ArchRule nothingOutsideDependsOnTheLeaves = noClasses()
            .that().resideOutsideOfPackages(PARTNER, TRADE)
            .should().dependOnClassesThat(resideInAnyPackage(PARTNER, TRADE))
            .allowEmptyShould(true)
            .because("partner and trade are leaf packages: other packages reach them through ports and SQL");

    @ArchTest
    static final ArchRule partnerDoesNotDependOnTrade = noClasses()
            .that().resideInAPackage(PARTNER)
            .should().dependOnClassesThat(resideInAPackage(TRADE))
            .allowEmptyShould(true)
            .because("trade uses partner, never the other way round");
}
