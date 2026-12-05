package com.marianciuc.nexifly.users.subscription;

import java.time.Clock;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.plan.Entitlements;
import com.marianciuc.nexifly.commons.plan.Plan;
import com.marianciuc.nexifly.commons.plan.PlanErrors;
import com.marianciuc.nexifly.commons.plan.PlanModule;
import com.marianciuc.nexifly.users.domain.Company;
import com.marianciuc.nexifly.users.subscription.PlanProperties.ModuleDef;
import com.marianciuc.nexifly.users.subscription.PlanProperties.PlanDef;
import com.marianciuc.nexifly.users.support.AuditLog;
import com.marianciuc.nexifly.users.support.UserEvents;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Company subscriptions (WS-0): plan + modules of a company, the entitlements computed from the plan catalogue
 * ({@link PlanProperties}) and their publication as CompanyEntitlementsChanged. Writes publish in the same
 * transaction and mark the row published; rows changed otherwise are picked up by {@link EntitlementsPublisher}.
 */
@Service
public class SubscriptionService {

    private final CompanySubscriptionRepository subscriptions;
    private final CompanySubscriptionHistoryRepository history;
    private final PlanProperties plans;
    private final UserEvents events;
    private final AuditLog audit;
    private final Clock clock;

    public SubscriptionService(CompanySubscriptionRepository subscriptions,
                               CompanySubscriptionHistoryRepository history, PlanProperties plans,
                               UserEvents events, AuditLog audit, Clock clock) {
        this.subscriptions = subscriptions;
        this.history = history;
        this.plans = plans;
        this.events = events;
        this.audit = audit;
        this.clock = clock;
    }

    /** Entitlements of the company; no subscription row → {@link Entitlements#startDefaults()}. */
    @Transactional(readOnly = true)
    public Entitlements entitlements(UUID companyId) {
        return subscriptions.findById(companyId).map(this::entitlements).orElseGet(Entitlements::startDefaults);
    }

    @Transactional(readOnly = true)
    public boolean marketEnabled(UUID companyId) {
        return entitlements(companyId).has(PlanModule.MARKET);
    }

    /** Called from {@code CompanyService.register} in its transaction: START plan, writes the row and the event. */
    @Transactional
    public void createFor(Company company, boolean market) {
        CompanySubscription s = new CompanySubscription();
        s.setCompanyId(company.getId());
        s.setPlan(Plan.START);
        s.setModules(codes(market ? Set.of(PlanModule.MARKET) : Set.of()));
        s.setChangedAt(clock.instant());
        s.setChangedBy(audit.actorName());
        s.setVersion(1);
        publish(subscriptions.save(s));
    }

    /**
     * Switches plan and modules, writes a history row and the event (version + 1). {@code platformOverride} = a
     * platform admin acting: it will skip the downgrade check (WS-0 later task); module availability always applies.
     */
    @Transactional
    public CompanySubscription change(UUID companyId, Plan plan, Set<PlanModule> modules, boolean platformOverride) {
        for (PlanModule m : modules) {
            ModuleDef def = plans.modules().get(m);
            if (def == null || !def.available()) {
                throw new ConflictException(PlanErrors.MODULE_NOT_AVAILABLE, "Module " + m + " is not available yet");
            }
        }
        CompanySubscription s = subscriptions.findForUpdate(companyId).orElse(null);
        CompanySubscriptionHistory h = new CompanySubscriptionHistory();
        h.setId(UUID.randomUUID());
        h.setCompanyId(companyId);
        if (s == null) {
            s = new CompanySubscription();
            s.setCompanyId(companyId);
        } else {
            h.setFromPlan(s.getPlan());
            h.setFromModules(new LinkedHashSet<>(s.getModules()));
        }
        s.setPlan(plan);
        s.setModules(codes(modules));
        s.setChangedAt(clock.instant());
        s.setChangedBy(audit.actorName());
        s.setVersion(s.getVersion() + 1);
        h.setToPlan(plan);
        h.setToModules(new LinkedHashSet<>(s.getModules()));
        h.setChangedAt(s.getChangedAt());
        h.setChangedBy(s.getChangedBy());
        history.save(h);
        return publish(subscriptions.save(s));
    }

    /** Entitlements of a stored subscription (plan catalogue + its modules). */
    Entitlements entitlements(CompanySubscription s) {
        PlanDef def = plans.plans().get(s.getPlan());
        if (def == null) {
            throw new IllegalStateException("nexlify.plans.plans has no entry for " + s.getPlan());
        }
        Set<PlanModule> modules = EnumSet.noneOf(PlanModule.class);
        s.getModules().forEach(code -> modules.add(PlanModule.valueOf(code)));
        return new Entitlements(s.getPlan(), modules, def.features(), def.maxWarehouses(), def.maxUsers(),
                def.maxDocumentsPerMonth());
    }

    /** Module codes in declaration order (stable CSV). */
    static Set<String> codes(Set<PlanModule> modules) {
        return modules.stream().sorted().map(Enum::name).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private CompanySubscription publish(CompanySubscription s) {
        events.entitlementsChanged(s.getCompanyId(), s.getVersion(), entitlements(s));
        s.setPublishedVersion(s.getVersion());
        return s;
    }
}
