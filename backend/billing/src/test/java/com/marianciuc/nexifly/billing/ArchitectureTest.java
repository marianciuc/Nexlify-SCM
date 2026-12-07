package com.marianciuc.nexifly.billing;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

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

    static final String BASE = "com.marianciuc.nexifly.billing";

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

    /** WS-3 package layout ({@code web → direct → ksef → invoice}): only web and direct itself use direct. */
    @ArchTest
    static final ArchRule directIsUsedOnlyByWebAndDirect = noClasses()
            .that().resideInAPackage(BASE + "..")
            .and().resideOutsideOfPackages(BASE + ".web..", BASE + ".direct..")
            .should().dependOnClassesThat().resideInAPackage(BASE + ".direct..")
            .allowEmptyShould(true)
            .because("WS-3 plan: nothing outside web and direct imports direct");

    /** invoice offers ports; it never knows the direct-invoice module or KSeF. */
    @ArchTest
    static final ArchRule invoiceDependsOnNeitherDirectNorKsef = noClasses()
            .that().resideInAPackage(BASE + ".invoice..")
            .should().dependOnClassesThat().resideInAnyPackage(BASE + ".direct..", BASE + ".ksef..", BASE + ".settlement..")
            .allowEmptyShould(true)
            .because("WS-3/WS-4 plan: invoice imports neither direct, ksef nor settlement (no new package cycles)");

    /** WS-4: settlement uses only invoice, common and company of this service. */
    @ArchTest
    static final ArchRule settlementStaysInsideItsDependencies = noClasses()
            .that().resideInAPackage(BASE + ".settlement..")
            .should().dependOnClassesThat().resideInAnyPackage(BASE + ".direct..", BASE + ".ksef..", BASE + ".payment..",
                    BASE + ".finance..", BASE + ".messaging..", BASE + ".web..", BASE + ".credit..", BASE + ".commission..",
                    BASE + ".config..")
            .allowEmptyShould(true)
            .because("WS-4 plan: settlement -> invoice, common, company only");

    /** WS-4: nothing outside settlement imports it; invoice and direct reach it through ports in invoice. */
    @ArchTest
    static final ArchRule nothingOutsideSettlementUsesIt = noClasses()
            .that().resideInAPackage(BASE + "..")
            .and().resideOutsideOfPackage(BASE + ".settlement..")
            .should().dependOnClassesThat().resideInAPackage(BASE + ".settlement..")
            .allowEmptyShould(true)
            .because("WS-4 plan: settlement is a leaf module (web for it lives inside settlement.web)");

    /** ksef sits below direct. */
    @ArchTest
    static final ArchRule ksefDoesNotDependOnDirect = noClasses()
            .that().resideInAPackage(BASE + ".ksef..")
            .should().dependOnClassesThat().resideInAPackage(BASE + ".direct..")
            .allowEmptyShould(true)
            .because("WS-3 plan: ksef never imports direct");

    /** The self-signed certificate generator is for the KSeF TEST environment only: nothing outside ksef may use it. */
    @ArchTest
    static final ArchRule testCertificatesStayInsideKsef = noClasses()
            .that().resideOutsideOfPackage(BASE + ".ksef..")
            .should().dependOnClassesThat().haveFullyQualifiedName(BASE + ".ksef.http.SelfSignedCertificates")
            .allowEmptyShould(true)
            .because("WS-3 Task 10: self-signed certificates are TEST-only and not part of any public API surface");

    /** Constructor injection only. */
    @ArchTest
    static final ArchRule noFieldInjection = FreezingArchRule.freeze(NO_CLASSES_SHOULD_USE_FIELD_INJECTION);
}
