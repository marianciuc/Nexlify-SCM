package com.marianciuc.nexifly.analytics;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.domain.properties.HasName;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.freeze.FreezingArchRule;

/**
 * T-ARCH-01 (vault note 16 §2, §8; BL-42). Rules that the code base already violates are wrapped in
 * {@link FreezingArchRule}: the known violations are recorded in {@code src/test/resources/archunit_store} and only
 * <em>new</em> violations fail the build (ratchet — fixing a violation shrinks the store automatically).
 */
@AnalyzeClasses(packages = ArchitectureTest.BASE, importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    static final String BASE = "com.marianciuc.nexifly.analytics";

    /** T-ARCH-01a: the domain layer does not depend on Spring. */
    @ArchTest
    static final ArchRule domainDoesNotDependOnSpring = FreezingArchRule.freeze(noClasses()
            .that().resideInAPackage(BASE + "..domain..")
            .should().dependOnClassesThat().resideInAPackage("org.springframework..")
            .allowEmptyShould(true)
            .because("T-ARCH-01: domain.. is framework-free (vault note 16 §8)"));

    /** T-ARCH-01b: controllers never call repositories directly (always through a service). */
    @ArchTest
    static final ArchRule controllersDoNotUseRepositories = FreezingArchRule.freeze(noClasses()
            .that().areAnnotatedWith("org.springframework.web.bind.annotation.RestController")
            .or().areAnnotatedWith("org.springframework.stereotype.Controller")
            .should().dependOnClassesThat(assignableTo("org.springframework.data.repository.Repository")
                    .or(com.tngtech.archunit.core.domain.properties.CanBeAnnotated.Predicates
                            .annotatedWith("org.springframework.stereotype.Repository")))
            .allowEmptyShould(true)
            .because("T-ARCH-01: controllers -> services -> repositories (vault note 16 §8)"));

    /** T-ARCH-01c: no cycles between the top-level packages of the service. */
    @ArchTest
    static final ArchRule noPackageCycles = FreezingArchRule.freeze(slices()
            .matching(BASE + ".(*)..")
            .should().beFreeOfCycles()
            .allowEmptyShould(true)
            .because("T-ARCH-01: no package cycles (vault note 16 §8)"));

    /** Service boundaries: a service only depends on its own packages and platform-commons, never on another service. */
    @ArchTest
    static final ArchRule noCrossServiceDependencies = noClasses()
            .that().resideInAPackage(BASE + "..")
            .should().dependOnClassesThat(resideInAPackage("com.marianciuc.nexifly..")
                    .and(not(resideInAnyPackage(BASE + "..", "com.marianciuc.nexifly.commons.."))))
            .allowEmptyShould(true)
            .because("ADR-001: services are coupled only by HTTP contracts and events");

    /** Events leave the service only through the transactional outbox (ADR-019), never through a raw producer. */
    @ArchTest
    static final ArchRule eventsOnlyViaOutbox = noClasses()
            .that().resideInAPackage(BASE + "..")
            .should().dependOnClassesThat().resideInAnyPackage("org.apache.kafka.clients.producer..")
            .orShould().dependOnClassesThat().haveFullyQualifiedName("org.springframework.kafka.core.KafkaTemplate")
            .allowEmptyShould(true)
            .because("ADR-019: publish with OutboxWriter.write(...) inside the business transaction");

    /** Constructor injection only. */
    @ArchTest
    static final ArchRule noFieldInjection = FreezingArchRule.freeze(NO_CLASSES_SHOULD_USE_FIELD_INJECTION);

    /** WS-5: the forecast slice is a leaf, no other package of the service imports it. */
    @ArchTest
    static final ArchRule nothingOutsideForecastDependsOnIt = noClasses()
            .that().resideOutsideOfPackage(BASE + ".forecast..")
            .should().dependOnClassesThat().resideInAPackage(BASE + ".forecast..")
            .allowEmptyShould(true)
            .because("WS-5 plan: nothing outside forecast imports forecast");

    /** WS-5: the plan projection depends on nothing else in analytics. */
    @ArchTest
    static final ArchRule planDependsOnNothingElseInAnalytics = noClasses()
            .that().resideInAPackage(BASE + ".plan..")
            .should().dependOnClassesThat(resideInAPackage(BASE + "..").and(not(resideInAPackage(BASE + ".plan.."))))
            .allowEmptyShould(true)
            .because("WS-5 plan: plan is a small independent slice");

    /** WS-5: forecast may use plan, the projection.Json helper, its own packages and commons only. */
    @ArchTest
    static final ArchRule forecastDependsOnlyOnPlanProjectionJsonAndCommons = noClasses()
            .that().resideInAPackage(BASE + ".forecast..")
            .should().dependOnClassesThat(resideInAPackage(BASE + "..")
                    .and(not(resideInAnyPackage(BASE + ".forecast..", BASE + ".plan..")))
                    .and(not(HasName.Predicates.name(BASE + ".projection.Json"))))
            .allowEmptyShould(true)
            .because("WS-5 plan: forecast -> plan, projection.Json, commons");

    /** WS-5: the forecast math is pure: no Spring, no JDBC, no Jackson (2 or 3). */
    @ArchTest
    static final ArchRule forecastDomainIsPure = noClasses()
            .that().resideInAPackage(BASE + ".forecast.domain..")
            .should().dependOnClassesThat().resideInAnyPackage("org.springframework..", "java.sql..", "javax.sql..",
                    "com.fasterxml.jackson..", "tools.jackson..")
            .allowEmptyShould(true)
            .because("WS-5 plan: forecast.domain depends on no Spring, JDBC or Jackson");
}
