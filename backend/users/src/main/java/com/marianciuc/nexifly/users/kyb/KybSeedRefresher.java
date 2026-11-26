package com.marianciuc.nexifly.users.kyb;

import com.marianciuc.nexifly.users.domain.Repositories.CompanyRepository;
import com.marianciuc.nexifly.users.domain.Repositories.VerificationCaseRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Profile {@code local}: seeded KYB cases (db/seed) carry no registry results; run the mocked registry checks once so
 * the officer queue shows registries, risk factors and tiers.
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
                .filter(v -> "[]".equals(v.getRegistriesJson()))
                .forEach(v -> companies.findById(v.getCompanyId()).ifPresent(c -> {
                    kyb.runChecks(c, v);
                    if (v.getDecisionTier() == null && v.getStatus() == com.marianciuc.nexifly.users.domain.VerificationCase.Status.VERIFIED) {
                        v.setDecisionTier(v.getKybTier());
                    }
                    log.info("Seeded KYB case {} for {}: {} points, tier {}", v.getId(), c.getName(), v.getKybPoints(),
                            v.getKybTier());
                })));
    }
}
