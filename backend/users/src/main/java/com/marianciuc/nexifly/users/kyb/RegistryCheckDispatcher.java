package com.marianciuc.nexifly.users.kyb;

import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.Executor;

import com.marianciuc.nexifly.commons.context.CorrelationId;
import com.marianciuc.nexifly.users.config.KybProperties;
import com.marianciuc.nexifly.users.domain.Company;
import com.marianciuc.nexifly.users.domain.KybMonitoringCheck;
import com.marianciuc.nexifly.users.domain.Repositories.CompanyRepository;
import com.marianciuc.nexifly.users.domain.Repositories.KybMonitoringCheckRepository;
import com.marianciuc.nexifly.users.domain.Repositories.VerificationCaseRepository;
import com.marianciuc.nexifly.users.domain.VerificationCase;
import com.marianciuc.nexifly.users.kyb.registry.RegistryApi;
import com.marianciuc.nexifly.users.kyb.registry.RegistryGateway;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends registry-check requests to integration (note 37 §4) outside the business transaction: right after commit,
 * and again from a ShedLock job for requests that failed (integration down at that moment) or whose
 * {@code RegistryCheckCompleted} never arrived. Integration deduplicates by {@code caseId}.
 */
@Component
public class RegistryCheckDispatcher {

    private static final Logger log = LoggerFactory.getLogger(RegistryCheckDispatcher.class);

    private final RegistryGateway gateway;
    private final VerificationCaseRepository cases;
    private final KybMonitoringCheckRepository monitoring;
    private final CompanyRepository companies;
    private final TransactionTemplate tx;
    private final KybProperties props;
    private final Clock clock;
    private final Executor executor;

    public RegistryCheckDispatcher(RegistryGateway gateway, VerificationCaseRepository cases,
                                   KybMonitoringCheckRepository monitoring, CompanyRepository companies,
                                   PlatformTransactionManager txManager, KybProperties props, Clock clock,
                                   @Qualifier("kybDispatchExecutor") Executor executor) {
        this.gateway = gateway;
        this.cases = cases;
        this.monitoring = monitoring;
        this.companies = companies;
        // own transactions: dispatching may run from an afterCommit callback (REQUIRED would join the finished one)
        this.tx = new TransactionTemplate(txManager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.props = props;
        this.clock = clock;
        this.executor = executor;
    }

    /** Dispatches the case's pending request once the current transaction commits. */
    public void dispatchAfterCommit(UUID caseId) {
        String correlation = MDC.get(CorrelationId.MDC_KEY);
        afterCommit(() -> executor.execute(() -> withCorrelation(correlation, () -> dispatchCase(caseId))));
    }

    public void dispatchMonitoringAfterCommit(UUID monitoringId) {
        String correlation = MDC.get(CorrelationId.MDC_KEY);
        afterCommit(() -> executor.execute(() -> withCorrelation(correlation, () -> dispatchMonitoring(monitoringId))));
    }

    private static void withCorrelation(String correlation, Runnable action) {
        String previous = MDC.get(CorrelationId.MDC_KEY);
        if (correlation != null) {
            MDC.put(CorrelationId.MDC_KEY, correlation);
        }
        try {
            action.run();
        } finally {
            if (previous == null) {
                MDC.remove(CorrelationId.MDC_KEY);
            } else {
                MDC.put(CorrelationId.MDC_KEY, previous);
            }
        }
    }

    /** @return true when integration accepted the request */
    public boolean dispatchCase(UUID caseId) {
        RegistryApi.CheckRequest request = tx.execute(s -> cases.findById(caseId)
                .filter(VerificationCase::checksRunning)
                .flatMap(v -> companies.findById(v.getCompanyId()).map(c -> new RegistryApi.CheckRequest(v.getId(),
                        c.getId(), c.getNip(), c.getBankIban(), c.isEuTrade(), v.isChecksRerun() ? "RECHECK" : "VERIFICATION",
                        v.isChecksRerun(), false)))
                .orElse(null));
        if (request == null) {
            return false;
        }
        try {
            UUID checkId = gateway.requestChecks(request);
            tx.executeWithoutResult(s -> cases.findById(caseId).filter(VerificationCase::checksRunning).ifPresent(v -> {
                v.setChecksDispatchedAt(clock.instant());
                v.setRegistryCheckId(checkId);
            }));
            return true;
        } catch (RuntimeException e) {
            log.warn("KYB case {}: registry check request to integration failed, will retry: {}", caseId, e.getMessage());
            return false;
        }
    }

    public boolean dispatchMonitoring(UUID monitoringId) {
        RegistryApi.CheckRequest request = tx.execute(s -> monitoring.findById(monitoringId)
                .filter(m -> m.getCompletedAt() == null)
                .flatMap(m -> companies.findById(m.getCompanyId()).map((Company c) -> new RegistryApi.CheckRequest(
                        m.getId(), c.getId(), c.getNip(), c.getBankIban(), c.isEuTrade(), "MONITORING", false, true)))
                .orElse(null));
        if (request == null) {
            return false;
        }
        try {
            UUID checkId = gateway.requestChecks(request);
            tx.executeWithoutResult(s -> monitoring.findById(monitoringId).ifPresent(m -> {
                m.setDispatchedAt(clock.instant());
                m.setRegistryCheckId(checkId);
            }));
            return true;
        } catch (RuntimeException e) {
            log.warn("KYB monitoring {}: registry check request to integration failed, will retry: {}", monitoringId,
                    e.getMessage());
            return false;
        }
    }

    /** Re-sends requests that were never accepted, or accepted but not answered within {@code redispatch-after}. */
    @Scheduled(fixedDelayString = "${nexlify.users.kyb.dispatch-interval-ms:30000}",
            initialDelayString = "${nexlify.users.kyb.dispatch-initial-delay-ms:15000}")
    @SchedulerLock(name = "users-kyb-registry-dispatch", lockAtMostFor = "PT5M", lockAtLeastFor = "PT5S")
    public void redispatch() {
        MDC.put(CorrelationId.MDC_KEY, UUID.randomUUID().toString());
        try {
            java.time.Instant now = clock.instant();
            java.time.Instant stale = now.minus(props.redispatchAfter());
            cases.findTop50ByChecksStatusAndChecksRequestedAtBeforeOrderByChecksRequestedAtAsc("RUNNING", now.minusSeconds(10))
                    .stream()
                    .filter(v -> v.getChecksDispatchedAt() == null || v.getChecksDispatchedAt().isBefore(stale))
                    .forEach(v -> dispatchCase(v.getId()));
            monitoring.findTop50ByCompletedAtIsNullAndRequestedAtBeforeOrderByRequestedAtAsc(now.minusSeconds(10)).stream()
                    .filter(m -> m.getDispatchedAt() == null || m.getDispatchedAt().isBefore(stale))
                    .forEach(m -> dispatchMonitoring(m.getId()));
        } finally {
            MDC.remove(CorrelationId.MDC_KEY);
        }
    }

    private static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }
}
