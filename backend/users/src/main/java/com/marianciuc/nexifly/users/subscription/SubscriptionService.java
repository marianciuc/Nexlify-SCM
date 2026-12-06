package com.marianciuc.nexifly.users.subscription;

import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.plan.Entitlements;
import com.marianciuc.nexifly.commons.plan.Plan;
import com.marianciuc.nexifly.commons.plan.PlanErrors;
import com.marianciuc.nexifly.commons.plan.PlanLimit;
import com.marianciuc.nexifly.commons.plan.PlanModule;
import com.marianciuc.nexifly.users.domain.AppUser;
import com.marianciuc.nexifly.users.domain.Company;
import com.marianciuc.nexifly.users.domain.Repositories.AppUserRepository;
import com.marianciuc.nexifly.users.subscription.SubscriptionDtos.Catalog;
import com.marianciuc.nexifly.users.subscription.SubscriptionDtos.ModuleItem;
import com.marianciuc.nexifly.users.subscription.SubscriptionDtos.PlanItem;
import com.marianciuc.nexifly.users.subscription.SubscriptionDtos.SubscriptionView;
import com.marianciuc.nexifly.users.subscription.PlanProperties.ModuleDef;
import com.marianciuc.nexifly.users.subscription.PlanProperties.PlanDef;
import com.marianciuc.nexifly.users.support.AuditLog;
import com.marianciuc.nexifly.users.support.UserEvents;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * Company subscriptions (WS-0): plan + modules of a company, the entitlements computed from the plan catalogue
 * ({@link PlanProperties}) and their publication as CompanyEntitlementsChanged. Writes publish in the same
 * transaction and mark the row published; rows changed otherwise are picked up by {@link EntitlementsPublisher}.
 */
@Service
public class SubscriptionService {

    /** A plan code the catalogue ({@code nexlify.plans.plans}) does not offer. */
    public static final String PLAN_NOT_AVAILABLE = "PLAN_NOT_AVAILABLE";

    private final CompanySubscriptionRepository subscriptions;
    private final CompanySubscriptionHistoryRepository history;
    private final PlanProperties plans;
    private final UserEvents events;
    private final AuditLog audit;
    private final Clock clock;
    private AppUserRepository users;
    private InventoryUsageClient inventory;
    private TransactionTemplate tx;
    @PersistenceContext
    private EntityManager em;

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

    @Autowired
    void setUsers(AppUserRepository users) {
        this.users = users;
    }

    @Autowired
    void setTransactionManager(PlatformTransactionManager txManager) {
        this.tx = new TransactionTemplate(txManager);
    }

    @Autowired
    void setInventory(InventoryUsageClient inventory) {
        this.inventory = inventory;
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
     * platform admin acting: it skips the downgrade check; module availability always applies. The downgrade check
     * only looks at limits the target plan tightens, so upgrades and module toggles always pass. The warehouse count
     * is read from inventory BEFORE the transaction and the row lock are taken (no HTTP call under the lock).
     * {@code modules == null} keeps the company's current modules (an empty set = no modules). A plan missing from
     * the catalogue → 409 PLAN_NOT_AVAILABLE. Same plan and modules as now → no-op: no version bump, no history row,
     * no event.
     */
    public CompanySubscription change(UUID companyId, Plan plan, Set<PlanModule> modules, boolean platformOverride) {
        PlanDef target = plans.plans().get(plan);
        if (target == null) {
            throw new ConflictException(PLAN_NOT_AVAILABLE, "Plan " + plan + " is not offered");
        }
        for (PlanModule m : modules == null ? Set.<PlanModule>of() : modules) {
            ModuleDef def = plans.modules().get(m);
            if (def == null || !def.available()) {
                throw new ConflictException(PlanErrors.MODULE_NOT_AVAILABLE, "Module " + m + " is not available yet");
            }
        }
        Integer warehouses = null;
        if (!platformOverride && tighter(target.maxWarehouses(), currentLimits(companyId).maxWarehouses())) {
            warehouses = inventory.warehouses(companyId);
        }
        Integer knownWarehouses = warehouses;
        return tx.execute(status -> doChange(companyId, plan, modules, platformOverride, knownWarehouses));
    }

    private CompanySubscription doChange(UUID companyId, Plan plan, Set<PlanModule> modules, boolean platformOverride,
                                         Integer warehouses) {
        CompanySubscription s = lock(companyId);
        Set<PlanModule> target = modules != null ? modules : s == null ? Set.of() : modulesOf(s);
        if (s != null && s.getPlan() == plan && s.getModules().equals(codes(target))) {
            return s;
        }
        if (!platformOverride) {
            requireDowngradeAllowed(companyId, plan, s == null ? Entitlements.startDefaults() : entitlements(s),
                    warehouses);
        }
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
        s.setModules(codes(target));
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

    /** {@link #change} and the resulting subscription view. */
    public SubscriptionView changeAndView(UUID companyId, Plan plan, Set<PlanModule> modules, boolean platformOverride) {
        change(companyId, plan, modules, platformOverride);
        return view(companyId);
    }

    @Transactional(readOnly = true)
    public SubscriptionView view(UUID companyId) {
        CompanySubscription s = subscriptions.findById(companyId).orElse(null);
        Entitlements e = s == null ? Entitlements.startDefaults() : entitlements(s);
        return new SubscriptionView(e.plan(), e.modules().stream().sorted().toList(),
                e.features().stream().sorted().toList(), e.maxWarehouses(), e.maxUsers(), e.maxDocumentsPerMonth(),
                usedUsers(companyId), s == null ? null : s.getChangedAt());
    }

    /** The plan catalogue as served by {@code GET /api/v1/plans}. */
    public Catalog catalog() {
        List<PlanItem> planItems = Arrays.stream(Plan.values()).filter(p -> plans.plans().containsKey(p)).map(p -> {
            PlanDef d = plans.plans().get(p);
            return new PlanItem(p, d.pricePln(), d.maxWarehouses(), d.maxUsers(), d.maxDocumentsPerMonth(),
                    d.features().stream().sorted().toList());
        }).toList();
        List<ModuleItem> moduleItems = Arrays.stream(PlanModule.values()).filter(m -> plans.modules().containsKey(m))
                .map(m -> new ModuleItem(m, plans.modules().get(m).available(), plans.modules().get(m).pricing()))
                .toList();
        return new Catalog(planItems, moduleItems);
    }

    /**
     * A new seat (invitation, reactivation) must fit into the plan's user limit: PLAN_LIMIT_EXCEEDED otherwise. The
     * company's subscription row is locked first, so parallel invitations cannot both take the last seat.
     */
    @Transactional
    public void requireUserSeat(UUID companyId) {
        CompanySubscription s = lock(companyId);
        Entitlements e = s == null ? Entitlements.startDefaults() : entitlements(s);
        e.requireRoom(PlanLimit.USERS, usedUsers(companyId));
    }

    /** Seats taken: users that are ACTIVE or INVITED. */
    long usedUsers(UUID companyId) {
        return users.countByCompanyIdAndStatusIn(companyId, List.of(AppUser.ACTIVE, AppUser.INVITED));
    }

    /**
     * Serialises seat/plan changes of one company: {@code SELECT … FOR UPDATE} on its subscription row; a company
     * without a row (not expected after V13) takes a transaction-scoped advisory lock instead.
     */
    private CompanySubscription lock(UUID companyId) {
        CompanySubscription s = subscriptions.findForUpdate(companyId).orElse(null);
        if (s == null) {
            em.createNativeQuery("select cast(pg_advisory_xact_lock(hashtextextended(?1, 0)) as text)")
                    .setParameter(1, "company-subscription:" + companyId).getSingleResult();
        }
        return s;
    }

    private Entitlements currentLimits(UUID companyId) {
        return subscriptions.findById(companyId).map(this::entitlements).orElseGet(Entitlements::startDefaults);
    }

    /** {@code null} = unlimited: a target limit is tighter when it is finite and below the current one. */
    private static boolean tighter(Integer target, Integer current) {
        return target != null && (current == null || target < current);
    }

    /**
     * Moving to a plan that TIGHTENS a limit the company already exceeds is blocked (409 PLAN_DOWNGRADE_BLOCKED);
     * limits that stay or loosen are not checked. {@code warehouses} was read before the lock (null = not read).
     */
    private void requireDowngradeAllowed(UUID companyId, Plan target, Entitlements current, Integer warehouses) {
        PlanDef def = plans.plans().get(target);
        if (def == null) {
            throw new IllegalStateException("nexlify.plans.plans has no entry for " + target);
        }
        if (tighter(def.maxUsers(), current.maxUsers())) {
            long used = usedUsers(companyId);
            if (used > def.maxUsers()) {
                throw new ConflictException(PlanErrors.PLAN_DOWNGRADE_BLOCKED,
                        "Plan " + target + " allows " + def.maxUsers() + " users, the company has " + used)
                        .withProperty("limit", PlanLimit.USERS.name())
                        .withProperty("max", def.maxUsers())
                        .withProperty("current", used);
            }
        }
        if (tighter(def.maxWarehouses(), current.maxWarehouses())) {
            // normally read before the lock; only a concurrent plan change can make it missing here
            int count = warehouses != null ? warehouses : inventory.warehouses(companyId);
            if (count > def.maxWarehouses()) {
                throw new ConflictException(PlanErrors.PLAN_DOWNGRADE_BLOCKED,
                        "Plan " + target + " allows " + def.maxWarehouses() + " warehouses, the company has " + count)
                        .withProperty("limit", PlanLimit.WAREHOUSES.name())
                        .withProperty("max", def.maxWarehouses())
                        .withProperty("current", count);
            }
        }
    }

    /** Entitlements of a stored subscription (plan catalogue + its modules). */
    Entitlements entitlements(CompanySubscription s) {
        PlanDef def = plans.plans().get(s.getPlan());
        if (def == null) {
            throw new IllegalStateException("nexlify.plans.plans has no entry for " + s.getPlan());
        }
        return new Entitlements(s.getPlan(), modulesOf(s), def.features(), def.maxWarehouses(), def.maxUsers(),
                def.maxDocumentsPerMonth());
    }

    /** Modules of a stored subscription. */
    private static Set<PlanModule> modulesOf(CompanySubscription s) {
        Set<PlanModule> modules = EnumSet.noneOf(PlanModule.class);
        s.getModules().forEach(code -> modules.add(PlanModule.valueOf(code)));
        return modules;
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
