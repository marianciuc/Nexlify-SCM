package com.marianciuc.nexifly.integration.registry;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;

import com.marianciuc.nexifly.commons.context.CorrelationId;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.integration.events.IntegrationEvents;
import com.marianciuc.nexifly.integration.registry.RegistryCheckDtos.CheckRequest;
import com.marianciuc.nexifly.integration.registry.RegistryCheckDtos.CheckView;
import com.marianciuc.nexifly.integration.registry.RegistryCheckDtos.LookupView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * KYB registry checks (note 37 §4, note 24 §5.5): users asks (202 + {@code checkId}, idempotent per {@code caseId}),
 * the adapters run off the request thread, the result is stored and published as {@code RegistryCheckCompleted}
 * through the outbox in one transaction. A RUNNING check whose worker died is re-executed by
 * {@link RegistryCheckSweeper}; the {@code run_token} makes sure only one execution completes it.
 */
public class RegistryCheckService {

    private static final Logger log = LoggerFactory.getLogger(RegistryCheckService.class);

    private final RegistryCheckRepository checks;
    private final RegistryCheckRunner runner;
    private final IntegrationEvents events;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    private final Clock clock;
    private final Executor executor;

    public RegistryCheckService(RegistryCheckRepository checks, RegistryCheckRunner runner, IntegrationEvents events,
                                TransactionTemplate tx, JsonMapper json, Clock clock, Executor executor) {
        this.checks = checks;
        this.runner = runner;
        this.events = events;
        this.tx = tx;
        this.json = json;
        this.clock = clock;
        this.executor = executor;
    }

    /** Accepts a check; a repeated request for the same case returns the same check (re-run only with {@code rerun}). */
    public RegistryCheckEn request(CheckRequest req) {
        RegistryCheckEn saved = tx.execute(s -> {
            Optional<RegistryCheckEn> existing = checks.findByCaseId(req.caseId());
            Instant now = clock.instant();
            RegistryCheckEn c;
            if (existing.isPresent()) {
                c = existing.get();
                if (!req.isRerun() || "RUNNING".equals(c.getStatus())) {
                    log.info("Registry check {} for case {} already {} (idempotent request)", c.getId(), c.getCaseId(),
                            c.getStatus());
                    return c;
                }
                c.setRuns(c.getRuns() + 1);
            } else {
                c = new RegistryCheckEn();
                c.setId(UUID.randomUUID());
                c.setCaseId(req.caseId());
                c.setRequestedAt(now);
                c.setRuns(1);
            }
            c.setCompanyId(req.companyId());
            c.setNip(req.nip());
            c.setIban(blankToNull(req.iban()));
            c.setEuTrade(req.isEuTrade());
            c.setPurpose(req.purpose() == null ? "VERIFICATION" : req.purpose());
            c.setRefresh(req.isRefresh());
            c.setStatus("RUNNING");
            c.setRunToken(UUID.randomUUID());
            c.setStartedAt(now);
            c.setCompletedAt(null);
            c.setCorrelationId(CorrelationId.currentOrNew());
            RegistryCheckEn stored = checks.save(c);
            UUID id = stored.getId();
            UUID token = stored.getRunToken();
            afterCommit(() -> executor.execute(() -> execute(id, token)));
            log.info("Registry check {} accepted for case {} company {} (NIP {}, purpose {}, run {})", id,
                    stored.getCaseId(), stored.getCompanyId(), stored.getNip(), stored.getPurpose(), stored.getRuns());
            return stored;
        });
        return saved;
    }

    public CheckView get(UUID checkId) {
        RegistryCheckEn c = checks.findById(checkId)
                .orElseThrow(() -> new NotFoundException("REGISTRY_CHECK_NOT_FOUND", "Registry check not found"));
        return view(c);
    }

    public LookupView lookup(String nip, String iban) {
        List<RegistryResult> results = runner.lookup(nip, blankToNull(iban));
        log.info("Registry lookup NIP {}: {}", nip, summary(results));
        return new LookupView(mode(results), results);
    }

    /** Runs the adapters for the given run of a check and completes it (only if that run is still current). */
    public void execute(UUID checkId, UUID runToken) {
        RegistryCheckEn c = checks.findById(checkId).orElse(null);
        if (c == null || !"RUNNING".equals(c.getStatus()) || !runToken.equals(c.getRunToken())) {
            return;
        }
        String previous = MDC.get(CorrelationId.MDC_KEY);
        if (c.getCorrelationId() != null) {
            MDC.put(CorrelationId.MDC_KEY, c.getCorrelationId().toString());
        }
        try {
            List<RegistryResult> results = runner.check(c.getNip(), c.getIban(), c.isRefresh());
            tx.executeWithoutResult(s -> {
                RegistryCheckEn row = checks.findById(checkId).orElse(null);
                if (row == null || !"RUNNING".equals(row.getStatus()) || !runToken.equals(row.getRunToken())) {
                    log.info("Registry check {} run superseded, result dropped", checkId);
                    return;
                }
                boolean partial = results.stream().anyMatch(r -> r.status() == RegistryResult.Status.UNAVAILABLE);
                row.setStatus(partial ? "PARTIAL" : "COMPLETED");
                row.setMode(mode(results));
                row.setResults(json.writeValueAsString(results));
                row.setCompletedAt(clock.instant());
                events.registryCheckCompleted(row, results);
                log.info("Registry check {} for case {} {} ({}): {}", row.getId(), row.getCaseId(), row.getStatus(),
                        row.getMode(), summary(results));
            });
        } catch (RuntimeException e) {
            log.error("Registry check {} failed, the sweeper will retry: {}", checkId, e.toString(), e);
        } finally {
            if (previous == null) {
                MDC.remove(CorrelationId.MDC_KEY);
            } else {
                MDC.put(CorrelationId.MDC_KEY, previous);
            }
        }
    }

    /** Re-executes RUNNING checks whose worker is gone (restart, crash). */
    public int resumeStale(java.time.Duration staleAfter) {
        List<RegistryCheckEn> stale = checks.findTop20ByStatusAndStartedAtBeforeOrderByStartedAtAsc("RUNNING",
                clock.instant().minus(staleAfter));
        for (RegistryCheckEn c : stale) {
            UUID token = UUID.randomUUID();
            Boolean claimed = tx.execute(s -> {
                RegistryCheckEn row = checks.findById(c.getId()).orElse(null);
                if (row == null || !"RUNNING".equals(row.getStatus())) {
                    return false;
                }
                row.setRunToken(token);
                row.setStartedAt(clock.instant());
                row.setRuns(row.getRuns() + 1);
                return true;
            });
            if (Boolean.TRUE.equals(claimed)) {
                log.warn("Registry check {} (case {}) was stuck in RUNNING, re-executing", c.getId(), c.getCaseId());
                execute(c.getId(), token);
            }
        }
        return stale.size();
    }

    CheckView view(RegistryCheckEn c) {
        List<RegistryResult> results = c.getResults() == null ? List.of()
                : json.readValue(c.getResults(), new TypeReference<List<RegistryResult>>() {
                });
        return new CheckView(c.getId(), c.getCaseId(), c.getCompanyId(), c.getPurpose(), c.getStatus(), c.getMode(),
                c.getRequestedAt(), c.getCompletedAt(), results);
    }

    static String mode(List<RegistryResult> results) {
        return results.stream().anyMatch(r -> "LIVE".equals(r.mode())) ? "LIVE" : "MOCK";
    }

    static String summary(List<RegistryResult> results) {
        StringBuilder sb = new StringBuilder();
        for (RegistryResult r : results) {
            sb.append(sb.isEmpty() ? "" : ", ").append(r.registry()).append('=').append(r.status())
                    .append(r.cached() ? "(cache)" : "");
        }
        return sb.toString();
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

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
