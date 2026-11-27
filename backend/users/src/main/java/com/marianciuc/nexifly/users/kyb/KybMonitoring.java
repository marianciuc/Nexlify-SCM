package com.marianciuc.nexifly.users.kyb;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.CorrelationId;
import com.marianciuc.nexifly.users.auth.SessionStore;
import com.marianciuc.nexifly.users.config.KybProperties;
import com.marianciuc.nexifly.users.domain.Company;
import com.marianciuc.nexifly.users.domain.KybEvent;
import com.marianciuc.nexifly.users.domain.KybMonitoringCheck;
import com.marianciuc.nexifly.users.domain.KybStatus;
import com.marianciuc.nexifly.users.domain.Repositories.AppUserRepository;
import com.marianciuc.nexifly.users.domain.Repositories.CompanyRepository;
import com.marianciuc.nexifly.users.domain.Repositories.KybEventRepository;
import com.marianciuc.nexifly.users.domain.Repositories.KybMonitoringCheckRepository;
import com.marianciuc.nexifly.users.domain.Repositories.VerificationCaseRepository;
import com.marianciuc.nexifly.users.domain.VerificationCase;
import com.marianciuc.nexifly.users.kyb.registry.RegistryApi;
import com.marianciuc.nexifly.users.kyb.registry.RegistryMerge;
import com.marianciuc.nexifly.users.support.UserEvents;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Re-verification (note 37 §6, BL-54), both under ShedLock:
 * <ul>
 *   <li><b>registry monitoring</b> - 1st of every month: re-asks the registries (fresh, cache bypassed) for every
 *   VERIFIED company; a VAT status change, new liquidation / insolvency flag, name or address change →
 *   {@code REVERIFICATION_DUE} (reason {@code REGISTRY_CHANGE}); a 100-point finding (inactive, liquidation,
 *   insolvency) → BLOCKED at once;</li>
 *   <li><b>periodic</b> - daily: VERIFIED past {@code reverifyAt} (12 months) → {@code REVERIFICATION_DUE}
 *   ({@code PERIODIC}); REVERIFICATION_DUE past the 14-day grace without a submitted re-verification → BLOCKED
 *   ({@code REVERIFICATION_MISSED}).</li>
 * </ul>
 * Capabilities are kept during REVERIFICATION_DUE (grace period), {@code CompanyReverificationRequired} is emitted.
 */
@Service
public class KybMonitoring {

    private static final Logger log = LoggerFactory.getLogger(KybMonitoring.class);
    private static final String SYSTEM = "System (monitoring KYB)";

    private final CompanyRepository companies;
    private final VerificationCaseRepository cases;
    private final KybMonitoringCheckRepository checks;
    private final KybEventRepository kybEvents;
    private final AppUserRepository users;
    private final SessionStore sessions;
    private final RegistryCheckDispatcher dispatcher;
    private final UserEvents events;
    private final KybProperties props;
    private final JsonMapper json;
    private final Clock clock;

    public KybMonitoring(CompanyRepository companies, VerificationCaseRepository cases, KybMonitoringCheckRepository checks,
                         KybEventRepository kybEvents, AppUserRepository users, SessionStore sessions,
                         RegistryCheckDispatcher dispatcher, UserEvents events, KybProperties props, JsonMapper json,
                         Clock clock) {
        this.companies = companies;
        this.cases = cases;
        this.checks = checks;
        this.kybEvents = kybEvents;
        this.users = users;
        this.sessions = sessions;
        this.dispatcher = dispatcher;
        this.events = events;
        this.props = props;
        this.json = json;
        this.clock = clock;
    }

    // ------------------------------------------------------------------------------------------ registry monitoring

    @Scheduled(cron = "${nexlify.users.kyb.monitoring-cron:0 0 3 1 * *}", zone = "Europe/Warsaw")
    @SchedulerLock(name = "users-kyb-registry-monitoring", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void monthlyMonitoring() {
        MDC.put(CorrelationId.MDC_KEY, UUID.randomUUID().toString());
        try {
            int n = requestMonitoring();
            log.info("KYB registry monitoring: requested fresh registry checks for {} verified companies", n);
        } finally {
            MDC.remove(CorrelationId.MDC_KEY);
        }
    }

    /** @return number of companies a monitoring check was requested for */
    @Transactional
    public int requestMonitoring() {
        Instant now = clock.instant();
        int n = 0;
        for (Company c : companies.findAllByDeletedFalseOrderByNameAsc()) {
            if (c.getStatus() != KybStatus.VERIFIED || c.isBlocked() || c.getCapabilities().contains("PLATFORM")) {
                continue;
            }
            KybMonitoringCheck m = new KybMonitoringCheck();
            m.setId(UUID.randomUUID());
            m.setCompanyId(c.getId());
            m.setRequestedAt(now);
            checks.save(m);
            dispatcher.dispatchMonitoringAfterCommit(m.getId());
            n++;
        }
        return n;
    }

    /** {@code RegistryCheckCompleted} of a monitoring run: compare with the baseline and act. */
    @Transactional
    public boolean applyMonitoringResults(RegistryApi.CheckCompleted e) {
        KybMonitoringCheck m = checks.findById(e.caseId()).orElse(null);
        if (m == null || m.getCompletedAt() != null) {
            return false;
        }
        Company c = companies.findById(m.getCompanyId()).orElse(null);
        m.setCompletedAt(clock.instant());
        m.setRegistryCheckId(e.checkId());
        if (c == null || c.getStatus() != KybStatus.VERIFIED || c.isBlocked()) {
            m.setOutcome("SKIPPED");
            return true;
        }
        RegistryRecord now = RegistryMerge.merge(c.getNip(), e.results() == null ? List.of() : e.results());
        Optional<RegistryRecord> baseline = cases.findFirstByCompanyIdAndRegistryRecordJsonIsNotNullOrderBySubmittedAtDesc(c.getId())
                .map(v -> json.readValue(v.getRegistryRecordJson(), RegistryRecord.class));
        List<String> changes = changes(c, baseline.orElse(null), now);
        List<String> severe = severe(now);
        m.setChanges(changes.isEmpty() && severe.isEmpty() ? null : String.join(", ", concat(severe, changes)));
        if (!severe.isEmpty()) {
            block(c, "OTHER", "REGISTRY_CHANGE: " + String.join(", ", severe));
            m.setOutcome("BLOCKED");
        } else if (!changes.isEmpty()) {
            requireReverification(c, "REGISTRY_CHANGE", changes);
            m.setOutcome("REVERIFICATION_DUE");
        } else {
            m.setOutcome("NO_CHANGE");
        }
        log.info("KYB monitoring of {} (check {}, mode {}): {}{}", c.getName(), e.checkId(), e.mode(), m.getOutcome(),
                m.getChanges() == null ? "" : " - " + m.getChanges());
        return true;
    }

    /** Registry facts that changed since the baseline (unanswered registries are not compared). */
    static List<String> changes(Company c, RegistryRecord before, RegistryRecord now) {
        List<String> out = new ArrayList<>();
        boolean vatAnswered = now.whiteListAnswered();
        String vatBefore = before != null && before.whiteListAnswered() ? before.statusVat() : "Czynny";
        if (vatAnswered && now.statusVat() != null && !now.statusVat().equalsIgnoreCase(vatBefore)) {
            out.add("VAT_STATUS " + vatBefore + " → " + now.statusVat());
        }
        boolean identityAnswered = !now.unavailableRegistries().contains("REGON");
        String nameBefore = before != null && before.legalName() != null ? before.legalName() : c.getName();
        if (identityAnswered && now.legalName() != null && KybScoring.similarity(nameBefore, now.legalName()) < 0.8) {
            out.add("NAME " + nameBefore + " → " + now.legalName());
        }
        String zipBefore = before != null && before.postalCode() != null ? before.postalCode() : c.getPostalCode();
        if (identityAnswered && now.postalCode() != null && zipBefore != null && !zipBefore.equals(now.postalCode())) {
            out.add("ADDRESS " + zipBefore + " → " + now.postalCode());
        }
        if (vatAnswered && c.getBankIban() != null && before != null && before.ibanWhitelisted(c.getBankIban())
                && !now.ibanWhitelisted(c.getBankIban())) {
            out.add("IBAN_REMOVED_FROM_WHITE_LIST");
        }
        return out;
    }

    /** 100-point findings (note 37 §5): registry inactive, liquidation or insolvency. */
    static List<String> severe(RegistryRecord now) {
        List<String> out = new ArrayList<>();
        if (!now.found() || !now.active()) {
            out.add("REGISTRY_INACTIVE");
        }
        now.flags().stream().filter(f -> List.of("LIQUIDATION", "BANKRUPTCY", "RESTRUCTURING").contains(f))
                .forEach(out::add);
        return out;
    }

    // ------------------------------------------------------------------------------------------ periodic

    @Scheduled(cron = "${nexlify.users.kyb.reverification-cron:0 30 2 * * *}", zone = "Europe/Warsaw")
    @SchedulerLock(name = "users-kyb-reverification", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    public void dailyReverification() {
        MDC.put(CorrelationId.MDC_KEY, UUID.randomUUID().toString());
        try {
            int[] r = periodic();
            log.info("KYB re-verification: {} companies due (PERIODIC), {} blocked (REVERIFICATION_MISSED)", r[0], r[1]);
        } finally {
            MDC.remove(CorrelationId.MDC_KEY);
        }
    }

    /** @return {due, blocked} */
    @Transactional
    public int[] periodic() {
        LocalDate today = LocalDate.now(clock);
        Instant now = clock.instant();
        int due = 0;
        int blocked = 0;
        for (Company c : companies.findAllByDeletedFalseOrderByNameAsc()) {
            if (c.isBlocked() || c.getCapabilities().contains("PLATFORM")) {
                continue;
            }
            if (c.getStatus() == KybStatus.VERIFIED && c.getReverifyAt() != null && !c.getReverifyAt().isAfter(today)) {
                requireReverification(c, "PERIODIC", List.of());
                due++;
            } else if (c.getStatus() == KybStatus.REVERIFICATION_DUE && c.getReverificationDueAt() != null
                    && c.getReverificationDueAt().isBefore(now) && !reverificationSubmitted(c)) {
                block(c, "REVERIFICATION_MISSED", "Brak ponownej weryfikacji w terminie");
                blocked++;
            }
        }
        return new int[] {due, blocked};
    }

    private boolean reverificationSubmitted(Company c) {
        Instant since = c.getReverificationDueAt().minus(props.reverificationGrace());
        return cases.findFirstByCompanyIdOrderBySubmittedAtDesc(c.getId())
                .filter(v -> "REVERIFICATION".equals(v.getType()) && v.isOpen()
                        && v.getStatus() != VerificationCase.Status.NEEDS_INFO && !v.getSubmittedAt().isBefore(since))
                .isPresent();
    }

    // ------------------------------------------------------------------------------------------ transitions

    void requireReverification(Company c, String reason, List<String> changes) {
        Instant now = clock.instant();
        Instant dueAt = now.plus(props.reverificationGrace());
        c.setStatus(KybStatus.REVERIFICATION_DUE);
        c.setReverificationDueAt(dueAt);
        c.setUpdatedAt(now);
        kybEvent(c.getId(), "REVERIFICATION_REQUIRED", dueAt, true,
                reason + (changes.isEmpty() ? "" : ": " + String.join(", ", changes)));
        events.companyReverificationRequired(c, reason, dueAt, changes);
        log.info("KYB: {} → REVERIFICATION_DUE ({}), due {}", c.getName(), reason, dueAt);
    }

    void block(Company c, String reason, String note) {
        Instant now = clock.instant();
        c.setBlocked(true);
        c.setBlockReason(reason);
        c.setBlockNote(note);
        c.setBlockedAt(now);
        c.setBlockedBy(SYSTEM);
        c.setUpdatedAt(now);
        users.findAllByCompanyIdOrderByCreatedAtAsc(c.getId()).forEach(u -> sessions.revokeAll(u.getId()));
        kybEvent(c.getId(), "BLOCKED", null, null, note);
        events.companyBlocked(c, reason);
        log.warn("KYB: {} BLOCKED ({}): {}", c.getName(), reason, note);
    }

    private void kybEvent(UUID companyId, String kind, Instant dueAt, Boolean open, String note) {
        KybEvent e = new KybEvent();
        e.setId(UUID.randomUUID());
        e.setCompanyId(companyId);
        e.setKind(kind);
        e.setAt(clock.instant());
        e.setActor(SYSTEM);
        e.setDueAt(dueAt);
        e.setOpen(open);
        e.setNote(note);
        kybEvents.save(e);
    }

    private static List<String> concat(List<String> a, List<String> b) {
        List<String> out = new ArrayList<>(a);
        out.addAll(b);
        return out;
    }
}
