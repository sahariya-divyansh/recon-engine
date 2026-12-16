package com.reconengine.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** Hexagonal architecture rules, enforced on every build. */
@AnalyzeClasses(packages = "com.reconengine", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule domainIsPureJava = classes()
            .that()
            .resideInAPackage("..domain..")
            .should()
            .onlyDependOnClassesThat()
            .resideInAnyPackage("java..", "com.reconengine..domain..", "com.reconengine.shared.error..")
            .because("business rules must be testable without Spring, a database or HTTP");

    @ArchTest
    static final ArchRule applicationDoesNotKnowAdapters = noClasses()
            .that()
            .resideInAPackage("..application..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("..adapter..")
            .because("use cases talk to the outside world only through ports");

    @ArchTest
    static final ArchRule applicationDoesNotUseJdbcOrHttp = noClasses()
            .that()
            .resideInAPackage("..application..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("java.sql..", "org.postgresql..", "org.springframework.web..", "jakarta.servlet..");

    @ArchTest
    static final ArchRule onlyAdaptersUseAdapters = noClasses()
            .that()
            .resideOutsideOfPackage("..adapter..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("..adapter..");

    @ArchTest
    static final ArchRule adaptersOfDifferentModulesAreIndependent =
            slices().matching("com.reconengine.(*).adapter..").should().notDependOnEachOther();

    @ArchTest
    static final ArchRule noModuleDependsOnTheSimulator = noClasses()
            .that()
            .resideOutsideOfPackage("com.reconengine.simulator..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.reconengine.simulator..")
            .because("the simulator is a sandbox stand-in for NPCI and the bank, plugged in through ports");

    @ArchTest
    static final ArchRule modulesAreFreeOfCycles =
            slices().matching("com.reconengine.(*)..").should().beFreeOfCycles();
}
