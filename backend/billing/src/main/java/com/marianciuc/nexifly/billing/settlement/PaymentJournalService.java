package com.marianciuc.nexifly.billing.settlement;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.SortedSet;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.settlement.AllocationTargets.AllocationRequest;
import com.marianciuc.nexifly.billing.settlement.AllocationTargets.LockedTargets;
import com.marianciuc.nexifly.billing.settlement.CounterpartyRefs.CounterpartyRef;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.PaymentInput;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.PaymentSummary;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.PaymentView;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.ReasonInput;
import com.marianciuc.nexifly.billing.settlement.cash.CashBook;
import com.marianciuc.nexifly.billing.settlement.cash.CashRegister;
import com.marianciuc.nexifly.billing.settlement.cash.CashRegisterRepository;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.web.PageResponse;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The payment journal (spec §5.4, §5.6, §7.2): KP/KW cash documents and bank, card and other payments, all created
 * {@code POSTED}; cancel; list and CSV.
 *
 * <p>Registering: field rules → counterparty from inventory (HTTP, <b>before</b> any transaction or lock) → company
 * lock → register checks → allocation targets (planned, checked, invoice locks) → warnings (on the amount and the
 * targets' payables) → {@link #post} → allocation. Every number is taken inside the transaction, so a refusal or a
 * 503 consumes none.
 */
@Service
public class PaymentJournalService {

    private static final int Q_MAX = 100;

    /** Filter of the journal list and export ({@code null}/false = no filter). */
    public record JournalFilter(LocalDate from, LocalDate to, String direction, String method, UUID registerId,
                                UUID counterpartyId, String status, boolean unallocatedOnly, String q) {
    }

    /** A CSV export; {@code truncated} when the filter matched more than {@code billing.settlement.csv-max-rows} rows. */
    public record CsvFile(String fileName, byte[] content, boolean truncated) {
    }

    /** The counterparty data copied into an entry. */
    public record PartyData(UUID counterpartyId, String name, String nip, String address) {
    }

    /** A validated entry to post; {@code register} is set (loaded under the lock) exactly for CASH. */
    public record NewEntry(UUID companyId, PaymentDirection direction, PaymentMethod method, PaymentPurpose purpose,
                           BigDecimal amount, LocalDate date, CashRegister register, PartyData party, String partyName,
                           String description, String bankReference, boolean splitPayment,
                           SortedSet<String> acknowledgedWarnings, UUID reversesEntryId) {
    }

    private final PaymentEntryRepository entries;
    private final CashRegisterRepository registers;
    private final CashBook book;
    private final CounterpartyRefs counterparties;
    private final SettlementLock lock;
    private final SettlementNumbers numbers;
    private final FinanceAuditLog audit;
    private final PaymentViews views;
    private final AllocationService allocations;
    private final AllocationTargets targets;
    private final SettlementProperties properties;
    private final EntityManager em;
    private final Clock clock;
    private final TransactionTemplate transaction;

    public PaymentJournalService(PaymentEntryRepository entries, CashRegisterRepository registers, CashBook book,
                                 CounterpartyRefs counterparties, SettlementLock lock, SettlementNumbers numbers,
                                 FinanceAuditLog audit, PaymentViews views, AllocationService allocations,
                                 AllocationTargets targets, SettlementProperties properties,
                                 EntityManager em, Clock clock, PlatformTransactionManager transactions) {
        this.entries = entries;
        this.registers = registers;
        this.book = book;
        this.counterparties = counterparties;
        this.lock = lock;
        this.numbers = numbers;
        this.audit = audit;
        this.views = views;
        this.allocations = allocations;
        this.targets = targets;
        this.properties = properties;
        this.em = em;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactions);
    }

    // ------------------------------------------------------------------------------------------ register

    /** Registers a payment; not transactional itself: the inventory call runs before the transaction opens. */
    public PaymentView register(PaymentInput in) {
        UUID company = TenantContext.requireCompanyId();
        BigDecimal amount = SettlementAmounts.positive(in == null ? null : in.amount(), "amount");
        List<FieldViolation> violations = PaymentRules.check(in, book.today());
        if (!violations.isEmpty()) {
            throw SettlementErrors.paymentInputInvalid(violations);
        }
        List<AllocationRequest> explicit = AllocationService.requests(in.allocations());
        boolean auto = Boolean.TRUE.equals(in.autoAllocate());
        PaymentDirection direction = PaymentDirection.valueOf(in.direction());
        PaymentMethod method = PaymentMethod.valueOf(in.method());
        PaymentPurpose purpose = PaymentPurpose.valueOf(in.purpose());
        if (auto && !explicit.isEmpty()) {
            throw SettlementErrors.allocationTargetInvalid("autoAllocate and allocations exclude each other");
        }
        if ((auto || !explicit.isEmpty()) && purpose != PaymentPurpose.COUNTERPARTY) {
            throw SettlementErrors.allocationTargetInvalid("Only a counterparty payment can be allocated");
        }
        PartyData party = purpose == PaymentPurpose.COUNTERPARTY ? party(company, in.counterpartyId()) : null;
        String bankReference = trimmed(in.bankReference());
        try {
            return transaction.execute(status -> {
                lock.lock(company);
                CashRegister register = null;
                if (method == PaymentMethod.CASH) {
                    register = registers.findByIdAndCompanyId(in.registerId(), company)
                            .orElseThrow(() -> new NotFoundException("Cash register " + in.registerId()));
                    if (CashRegister.ARCHIVED.equals(register.getStatus())) {
                        throw SettlementErrors.registerArchived(register.getCode());
                    }
                    book.requireDateInOpenPeriod(register, in.date());
                }
                if (bankReference != null
                        && entries.existsByCompanyIdAndBankReferenceAndStatus(company, bankReference, EntryStatus.POSTED)) {
                    throw SettlementErrors.duplicateReference(bankReference);
                }
                List<AllocationRequest> rows = auto
                        ? allocations.autoPlan(company, party.counterpartyId(), direction, amount) : explicit;
                if (rows.isEmpty() && purpose == PaymentPurpose.COUNTERPARTY && trimmed(in.description()) == null) {
                    throw SettlementErrors.paymentInputInvalid(List.of(new FieldViolation("description",
                            SettlementErrors.PAYMENT_INPUT_INVALID,
                            "A title (tytułem) is required when nothing is allocated")));
                }
                LockedTargets locked = rows.isEmpty() ? LockedTargets.NONE
                        : targets.lock(company, party.counterpartyId(), direction, null, rows);
                boolean hasNip = party != null && party.nip() != null && !party.nip().isBlank();
                SortedSet<String> warnings = PaymentWarnings.of(method, hasNip, amount, locked.payables(),
                        locked.anySplitPayment(), properties.cashLimit());
                List<String> acknowledged = in.acknowledgedWarnings() == null ? List.of() : in.acknowledgedWarnings();
                if (!acknowledged.containsAll(warnings)) {
                    throw SettlementErrors.warningsNotAcknowledged(warnings);
                }
                PaymentEntry e = post(new NewEntry(company, direction, method, purpose, amount, in.date(), register,
                        party, trimmed(in.partyName()), trimmed(in.description()), bankReference,
                        Boolean.TRUE.equals(in.splitPayment()), warnings, null));
                if (!rows.isEmpty()) {
                    allocations.allocate(e, rows, auto ? AllocationOrigin.AUTO : AllocationOrigin.USER, locked);
                }
                return views.view(e);
            });
        } catch (DataIntegrityViolationException e) {
            if (bankReference != null && String.valueOf(e.getMessage()).contains("uq_pe_bank_reference")) {
                throw SettlementErrors.duplicateReference(bankReference); // second line behind the check above
            }
            throw e;
        }
    }

    /** Inventory's view of the counterparty (fresh) or the last snapshot when inventory is down (stale, accepted). */
    private PartyData party(UUID company, UUID counterpartyId) {
        CounterpartyRef ref = counterparties.resolve(company, counterpartyId).orElseThrow(() ->
                SettlementErrors.counterpartyUnknown("Counterparty " + counterpartyId + " is unknown"));
        CounterpartySnapshot s = ref.snapshot();
        // an archived counterparty is accepted: its open documents still have to be settled (spec §5.10: an archived
        // supplier may be registered, so it must be payable, and an archived customer's receivable must be collectable)
        String address = CounterpartyRefs.address(s);
        return new PartyData(counterpartyId, s.getName(), s.getNip(), address.isEmpty() ? null : address);
    }

    /**
     * Posts an entry: number ({@code KP/KW/{code}} per register and year of the date, else {@code PB} per company),
     * the cash rule ({@link CashBook#apply}) for CASH, save, audit {@code PAYMENT_POSTED} (+ {@code WARNINGS_ACKNOWLEDGED}).
     * The caller holds the company lock and validated the entry (open period, archived register, warnings).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public PaymentEntry post(NewEntry n) {
        boolean cash = n.method() == PaymentMethod.CASH;
        if (cash) {
            book.apply(n.register(), n.date(), n.direction() == PaymentDirection.IN ? n.amount() : n.amount().negate());
        }
        String number = cash
                ? numbers.next(n.companyId(), n.direction() == PaymentDirection.IN
                        ? SettlementNumbers.kp(n.register().getCode()) : SettlementNumbers.kw(n.register().getCode()),
                        n.date().getYear(), SettlementNumbers.KP_WIDTH)
                : numbers.next(n.companyId(), SettlementNumbers.PB, n.date().getYear(), SettlementNumbers.PB_WIDTH);
        PaymentEntry e = new PaymentEntry();
        e.setId(UUID.randomUUID());
        e.setCompanyId(n.companyId());
        e.setNumber(number);
        e.setDirection(n.direction());
        e.setMethod(n.method());
        e.setPurpose(n.purpose());
        e.setAmount(Amounts.scale(n.amount()));
        e.setPaymentDate(n.date());
        e.setRegisterId(cash ? n.register().getId() : null);
        if (n.party() != null) {
            e.setCounterpartyId(n.party().counterpartyId());
            e.setCounterpartyName(n.party().name());
            e.setCounterpartyNip(n.party().nip());
            e.setCounterpartyAddress(n.party().address());
        }
        e.setPartyName(n.partyName());
        e.setDescription(n.description());
        e.setBankReference(n.bankReference());
        e.setSplitPayment(n.splitPayment());
        e.setAcknowledgedWarnings(n.acknowledgedWarnings() == null || n.acknowledgedWarnings().isEmpty() ? null
                : String.join(",", n.acknowledgedWarnings()));
        e.setReversesEntryId(n.reversesEntryId());
        e.setCreatedAt(clock.instant());
        TenantContext.current().ifPresent(u -> {
            e.setCreatedBy(u.userId());
            e.setCreatedByEmail(email(u));
        });
        entries.saveAndFlush(e);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("direction", e.getDirection().name());
        details.put("method", e.getMethod().name());
        details.put("purpose", e.getPurpose().name());
        details.put("amount", e.getAmount());
        details.put("date", e.getPaymentDate().toString());
        if (cash) {
            details.put("registerCode", n.register().getCode());
        }
        if (e.getCounterpartyId() != null) {
            details.put("counterpartyId", e.getCounterpartyId().toString());
        }
        audit.record(n.companyId(), FinanceAuditLog.PAYMENT_POSTED, FinanceAuditLog.PAYMENT, e.getId(), number, details);
        if (e.getAcknowledgedWarnings() != null) {
            audit.record(n.companyId(), FinanceAuditLog.WARNINGS_ACKNOWLEDGED, FinanceAuditLog.PAYMENT, e.getId(), number,
                    Map.of("warnings", List.copyOf(n.acknowledgedWarnings())));
        }
        return e;
    }

    // ------------------------------------------------------------------------------------------ cancel

    @Transactional
    public PaymentView cancel(UUID id, ReasonInput in) {
        String reason = SettlementAmounts.reason(in == null ? null : in.reason());
        UUID company = TenantContext.requireCompanyId();
        lock.lock(company);
        PaymentEntry e = require(company, id);
        if (e.getReversesEntryId() != null && TenantContext.current().map(CurrentUser::roles).orElse(java.util.Set.of())
                .stream().noneMatch(SettlementRoles.MANAGE_ROLES::contains)) {
            // a storno is created with MANAGE only, so only MANAGE may undo it
            throw new AccessDeniedException("Cancelling storno " + e.getNumber() + " needs COMPANY_ADMIN or COMPANY_FINANCE");
        }
        cancelEntry(e, reason);
        return views.view(e);
    }

    /**
     * Cancels a posted entry; the caller holds the company lock. Cancelled → 409 {@code PAYMENT_NOT_POSTED}; a cash
     * document dated before the open period, or any entry with a posted storno (cancel the storno first) → 409
     * {@code CASH_CANCEL_NOT_ALLOWED}; a KP's cancel goes through the cash
     * rule. Must run before the entry's own status change is written (the rule reads posted rows). First the entry's
     * live allocations are released (as source and as target, origin {@code PAYMENT_CANCELLED}), so the status change
     * meets {@code chk_pe_cancelled_unallocated}.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void cancelEntry(PaymentEntry e, String reason) {
        if (e.getStatus() != EntryStatus.POSTED) {
            throw SettlementErrors.notPosted(e.getNumber());
        }
        entries.findFirstByReversesEntryIdAndStatus(e.getId(), EntryStatus.POSTED).ifPresent(s -> {
            throw SettlementErrors.cashCancelReversed(e.getNumber(), s.getNumber());
        });
        allocations.releaseAllOf(e, AllocationOrigin.PAYMENT_CANCELLED, reason);
        if (e.getMethod() == PaymentMethod.CASH) {
            CashRegister r = registers.findById(e.getRegisterId()).orElseThrow();
            if (e.getPaymentDate().isBefore(book.openFrom(r))) {
                throw SettlementErrors.cashCancelNotAllowed(e.getNumber());
            }
            book.apply(r, e.getPaymentDate(),
                    e.getDirection() == PaymentDirection.IN ? e.getAmount().negate() : e.getAmount());
        }
        e.setStatus(EntryStatus.CANCELLED);
        e.setCancelReason(reason);
        e.setCancelledAt(clock.instant());
        TenantContext.current().ifPresent(u -> {
            e.setCancelledBy(u.userId());
            e.setCancelledByEmail(email(u));
        });
        entries.saveAndFlush(e);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("reason", reason);
        details.put("amount", e.getAmount());
        audit.record(e.getCompanyId(), FinanceAuditLog.PAYMENT_CANCELLED, FinanceAuditLog.PAYMENT, e.getId(),
                e.getNumber(), details);
    }

    // ------------------------------------------------------------------------------------------ read

    @Transactional(readOnly = true)
    public PaymentView get(UUID id) {
        return views.view(require(TenantContext.requireCompanyId(), id));
    }

    @Transactional(readOnly = true)
    public PageResponse<PaymentSummary> list(JournalFilter f, Pageable p) {
        UUID company = TenantContext.requireCompanyId();
        Where w = where(company, f);
        TypedQuery<Long> count = em.createQuery("select count(e)" + w.jpql(), Long.class);
        w.params().forEach(count::setParameter);
        long total = count.getSingleResult();
        List<PaymentEntry> rows = page(w, (int) p.getOffset(), p.getPageSize());
        return PageResponse.of(views.summaries(rows), p.getPageNumber(), p.getPageSize(), total);
    }

    /** The whole filtered journal as CSV, at most {@code billing.settlement.csv-max-rows} rows (newest first). */
    @Transactional(readOnly = true)
    public CsvFile csv(JournalFilter f) {
        UUID company = TenantContext.requireCompanyId();
        int max = properties.csvMaxRows();
        List<PaymentEntry> rows = page(where(company, f), 0, max + 1);
        boolean truncated = rows.size() > max;
        if (truncated) {
            rows = rows.subList(0, max);
        }
        Map<UUID, CashRegister> regs = views.registersOf(rows);
        List<List<String>> lines = new ArrayList<>(rows.size());
        for (PaymentEntry e : rows) {
            CashRegister r = e.getRegisterId() == null ? null : regs.get(e.getRegisterId());
            lines.add(java.util.Arrays.asList(e.getNumber(), e.getPaymentDate().toString(), PaymentViews.docType(e),
                    e.getDirection().name(), e.getMethod().name(), e.getPurpose().name(), e.getStatus().name(),
                    Amounts.str(e.getAmount()), Amounts.str(e.getAllocatedAmount()),
                    Amounts.str(PaymentViews.unallocated(e)), r == null ? null : r.getCode(), e.getCounterpartyName(),
                    e.getCounterpartyNip(), e.getPartyName(), e.getDescription(), e.getBankReference(),
                    String.valueOf(e.isSplitPayment()), e.getAcknowledgedWarnings(), e.getCreatedByEmail(),
                    e.getCancelReason()));
        }
        byte[] content = SettlementCsv.write(List.of("number", "date", "docType", "direction", "method", "purpose",
                "status", "amount", "allocated", "unallocated", "registerCode", "counterpartyName", "counterpartyNip",
                "partyName", "description", "bankReference", "splitPayment", "warnings", "createdByEmail",
                "cancelReason"), lines);
        String name = "platnosci_" + (f.from() == null ? "wszystkie" : f.from().toString()) + "_"
                + (f.to() == null ? "dzis" : f.to().toString()) + ".csv";
        return new CsvFile(name, content, truncated);
    }

    private record Where(String jpql, Map<String, Object> params) {
    }

    private Where where(UUID company, JournalFilter f) {
        StringBuilder jpql = new StringBuilder(" from PaymentEntry e where e.companyId = :company");
        Map<String, Object> params = new HashMap<>();
        params.put("company", company);
        if (f.from() != null && f.to() != null && f.from().isAfter(f.to())) {
            throw new BadRequestException("from must not be after to");
        }
        if (f.from() != null) {
            jpql.append(" and e.paymentDate >= :from");
            params.put("from", f.from());
        }
        if (f.to() != null) {
            jpql.append(" and e.paymentDate <= :to");
            params.put("to", f.to());
        }
        if (f.direction() != null && !f.direction().isBlank()) {
            jpql.append(" and e.direction = :direction");
            params.put("direction", value(PaymentDirection.class, f.direction(), "direction"));
        }
        if (f.method() != null && !f.method().isBlank()) {
            jpql.append(" and e.method = :method");
            params.put("method", value(PaymentMethod.class, f.method(), "method"));
        }
        if (f.status() != null && !f.status().isBlank()) {
            jpql.append(" and e.status = :status");
            params.put("status", value(EntryStatus.class, f.status(), "status"));
        }
        if (f.registerId() != null) {
            jpql.append(" and e.registerId = :register");
            params.put("register", f.registerId());
        }
        if (f.counterpartyId() != null) {
            jpql.append(" and e.counterpartyId = :counterparty");
            params.put("counterparty", f.counterpartyId());
        }
        if (f.unallocatedOnly()) {
            jpql.append(" and e.status = :posted and e.purpose = :allocatable and e.allocatedAmount < e.amount");
            params.put("posted", EntryStatus.POSTED);
            params.put("allocatable", PaymentPurpose.COUNTERPARTY);
        }
        if (f.q() != null && !f.q().isBlank()) {
            String q = f.q().trim().toLowerCase(Locale.ROOT);
            if (q.length() > Q_MAX) {
                throw new BadRequestException("q must be at most " + Q_MAX + " characters");
            }
            jpql.append(" and (lower(e.number) like :q escape '!' or lower(coalesce(e.counterpartyName, '')) like :q escape '!'"
                    + " or lower(coalesce(e.partyName, '')) like :q escape '!'"
                    + " or lower(coalesce(e.description, '')) like :q escape '!'"
                    + " or lower(coalesce(e.bankReference, '')) like :q escape '!')");
            params.put("q", "%" + q.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%");
        }
        return new Where(jpql.toString(), params);
    }

    private List<PaymentEntry> page(Where w, int offset, int limit) {
        TypedQuery<PaymentEntry> q = em.createQuery("select e" + w.jpql()
                + " order by e.paymentDate desc, e.number desc", PaymentEntry.class);
        w.params().forEach(q::setParameter);
        return q.setFirstResult(offset).setMaxResults(limit).getResultList();
    }

    private static <E extends Enum<E>> E value(Class<E> type, String raw, String field) {
        try {
            return Enum.valueOf(type, raw.trim());
        } catch (IllegalArgumentException e) {
            throw new BadRequestException(field + " must be one of " + java.util.Arrays.toString(type.getEnumConstants()));
        }
    }

    private PaymentEntry require(UUID company, UUID id) {
        return entries.findByIdAndCompanyId(id, company).orElseThrow(() -> new NotFoundException("Payment " + id));
    }

    private static String trimmed(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String email(CurrentUser u) {
        return u.email() != null && !u.email().isBlank() ? u.email() : String.valueOf(u.userId());
    }
}
