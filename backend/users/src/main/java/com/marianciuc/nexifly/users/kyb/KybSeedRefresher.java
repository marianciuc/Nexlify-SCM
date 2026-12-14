package com.marianciuc.nexifly.users.kyb;

import com.marianciuc.nexifly.users.domain.Repositories.CompanyRepository;
import com.marianciuc.nexifly.users.domain.Repositories.VerificationCaseRepository;
import com.marianciuc.nexifly.users.domain.VerificationCase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Profile {@code local}: seeded KYB cases (db/seed) carry no registry results, and cases scored before BL-54 have
 * no registry record from integration. Ask the integration registry ACL once for them, so the officer queue shows
 * registries, risk factors and tiers coming from the adapters (results arrive as {@code RegistryCheckCompleted};
 * if integration is not up yet, {@link RegistryCheckDispatcher} retries).
 */
@Component
@Profile("local")
class KybSeedRefresher implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(KybSeedRefresher.class);

    private final VerificationCaseRepository cases;
    private final CompanyRepository companies;
    private final KybService kyb;
    private final TransactionTemplate tx;

    KybSeedRefresher(VerificationCaseRepository cases, CompanyRepository companies, KybService kyb, TransactionTemplate tx) {
        this.cases = cases;
        this.companies = companies;
        this.kyb = kyb;
        this.tx = tx;
    }

    @Override
    public void run(ApplicationArguments args) {
        tx.executeWithoutResult(status -> cases.findAll().stream()
                .filter(v -> !v.checksRunning() && ("[]".equals(v.getRegistriesJson()) || v.getRegistryRecordJson() == null))
                .forEach(v -> companies.findById(v.getCompanyId()).ifPresent(c -> {
                    kyb.startChecks(c, v, false);
                    log.info("Seeded KYB case {} for {} ({}): registry checks requested from integration", v.getId(),
                            c.getName(), v.getStatus() == VerificationCase.Status.VERIFIED ? "verified" : "open");
                })));
    }
}
