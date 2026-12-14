package com.marianciuc.nexifly.billing.settlement.cash;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.settlement.FinanceAuditLog;
import com.marianciuc.nexifly.billing.settlement.PaymentEntryRepository;
import com.marianciuc.nexifly.billing.settlement.SettlementAmounts;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.CashRegisterInput;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.CashRegisterView;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.DayTotals;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.RegisterActions;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.ReportRef;
import com.marianciuc.nexifly.billing.settlement.SettlementErrors;
import com.marianciuc.nexifly.billing.settlement.SettlementLock;
import com.marianciuc.nexifly.billing.settlement.SettlementRoles;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Cash registers of the caller's company (spec §5.3, §7.1). The code (1–6 of {@code A-Z0-9}) is unique in the company
 * and never changes; the opening date and balance change only while the register has no document and no report;
 * archive needs a zero balance and no document in the open period. Writes take the company lock and are audited.
 */
@Service
@RequiredArgsConstructor
public class CashRegisterService {

    private static final Pattern CODE = Pattern.compile("[A-Z0-9]{1,6}");
    private static final LocalDate MIN_DATE = LocalDate.of(2000, 1, 1);
    private static final int NAME_MAX = 100;
    private static final int NOTE_MAX = 255;

    private final CashRegisterRepository registers;
    private final CashReportRepository reports;
    private final PaymentEntryRepository entries;
    private final CashBook book;
    private final SettlementLock lock;
    private final FinanceAuditLog audit;
    private final JdbcTemplate jdbc;
    private final EntityManager em;
    private final Clock clock;

    /** Statistics of one register for its view. */
    private record Stats(long documents, BigDecimal todayIn, BigDecimal todayOut, LocalDate lastDocumentDate) {
        static final Stats NONE = new Stats(0, Amounts.ZERO, Amounts.ZERO, null);
    }

    @Transactional(readOnly = true)
    public List<CashRegisterView> list(String status) {
        UUID company = TenantContext.requireCompanyId();
        List<CashRegister> rows;
        if (status == null || status.isBlank()) {
            rows = registers.findByCompanyIdOrderByCode(company);
        } else if (CashRegister.ACTIVE.equals(status) || CashRegister.ARCHIVED.equals(status)) {
            rows = registers.findByCompanyIdAndStatusOrderByCode(company, status);
        } else {
            throw new BadRequestException("status must be ACTIVE or ARCHIVED");
        }
        return views(company, rows);
    }

    @Transactional(readOnly = true)
    public CashRegisterView get(UUID id) {
        UUID company = TenantContext.requireCompanyId();
        return views(company, List.of(require(company, id))).getFirst();
    }

    @Transactional
    public CashRegisterView create(CashRegisterInput in) {
        UUID company = TenantContext.requireCompanyId();
        Valid v = validate(in, true);
        lock.lock(company);
        if (registers.existsByCompanyIdAndCode(company, v.code())) {
            throw SettlementErrors.registerCodeTaken(v.code());
        }
        CashRegister r = new CashRegister();
        r.setId(UUID.randomUUID());
        r.setCompanyId(company);
        r.setCode(v.code());
        r.setName(v.name());
        r.setOpeningDate(v.openingDate());
        r.setOpeningBalance(v.openingBalance());
        r.setBalance(v.openingBalance());
        r.setNote(v.note());
        r.setCreatedAt(clock.instant());
        TenantContext.current().ifPresent(u -> {
            r.setCreatedBy(u.userId());
            r.setCreatedByEmail(email(u));
        });
        try {
            registers.saveAndFlush(r);
        } catch (DataIntegrityViolationException e) {
            throw SettlementErrors.registerCodeTaken(v.code()); // second line: uq_cash_register_code
        }
        audit.record(company, FinanceAuditLog.REGISTER_CREATED, FinanceAuditLog.CASH_REGISTER, r.getId(), r.getCode(),
                state(r));
        return views(company, List.of(r)).getFirst();
    }

    @Transactional
    public CashRegisterView update(UUID id, CashRegisterInput in) {
        UUID company = TenantContext.requireCompanyId();
        lock.lock(company);
        CashRegister r = require(company, id);
        if (in != null && in.code() != null && !in.code().trim().equals(r.getCode())) {
            throw SettlementErrors.registerCodeImmutable(r.getCode());
        }
        if (CashRegister.ARCHIVED.equals(r.getStatus())) {
            throw SettlementErrors.registerArchived(r.getCode());
        }
        Valid v = validate(in, false);
        Map<String, Object> before = state(r);
        boolean openingChanged = !v.openingDate().equals(r.getOpeningDate())
                || v.openingBalance().compareTo(r.getOpeningBalance()) != 0;
        if (openingChanged) {
            if (entries.existsByRegisterId(r.getId()) || reports.existsByRegisterId(r.getId())) {
                throw SettlementErrors.registerOpeningLocked(r.getCode());
            }
            r.setOpeningDate(v.openingDate());
            r.setOpeningBalance(v.openingBalance());
            r.setBalance(v.openingBalance()); // no documents: the balance is the opening balance
        }
        r.setName(v.name());
        r.setNote(v.note());
        r.setUpdatedAt(clock.instant());
        TenantContext.current().ifPresent(u -> {
            r.setUpdatedBy(u.userId());
            r.setUpdatedByEmail(email(u));
        });
        registers.saveAndFlush(r);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("before", before);
        details.put("after", state(r));
        audit.record(company, FinanceAuditLog.REGISTER_UPDATED, FinanceAuditLog.CASH_REGISTER, r.getId(), r.getCode(),
                details);
        return views(company, List.of(r)).getFirst();
    }

    @Transactional
    public CashRegisterView archive(UUID id) {
        UUID company = TenantContext.requireCompanyId();
        lock.lock(company);
        CashRegister r = require(company, id);
        if (CashRegister.ARCHIVED.equals(r.getStatus())) {
            throw SettlementErrors.registerArchived(r.getCode());
        }
        if (r.getBalance().signum() != 0) {
            throw SettlementErrors.registerHasBalance(r.getCode(), r.getBalance());
        }
        CashReport latest = reports.findFirstByRegisterIdOrderByPeriodFromDesc(r.getId()).orElse(null);
        if (latest != null && CashReport.REOPENED.equals(latest.getStatus())
                || entries.existsByRegisterIdAndPaymentDateGreaterThanEqual(r.getId(), CashBook.openFrom(r, latest))) {
            throw SettlementErrors.registerPeriodOpen(r.getCode());
        }
        r.setStatus(CashRegister.ARCHIVED);
        r.setUpdatedAt(clock.instant());
        TenantContext.current().ifPresent(u -> {
            r.setUpdatedBy(u.userId());
            r.setUpdatedByEmail(email(u));
        });
        registers.saveAndFlush(r);
        audit.record(company, FinanceAuditLog.REGISTER_ARCHIVED, FinanceAuditLog.CASH_REGISTER, r.getId(), r.getCode(),
                Map.of("balance", Amounts.str(r.getBalance())));
        return views(company, List.of(r)).getFirst();
    }

    // ------------------------------------------------------------------------------------------ views

    private CashRegister require(UUID company, UUID id) {
        return registers.findByIdAndCompanyId(id, company)
                .orElseThrow(() -> new NotFoundException("Cash register " + id));
    }

    /** Views of {@code rows}: two batch queries (document statistics, latest reports), none per register. */
    private List<CashRegisterView> views(UUID company, List<CashRegister> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        LocalDate today = book.today();
        Map<UUID, Stats> stats = new HashMap<>();
        jdbc.query("""
                SELECT register_id, count(*) AS docs, max(payment_date) AS last_date,
                       COALESCE(SUM(amount) FILTER (WHERE status = 'POSTED' AND payment_date = ? AND direction = 'IN'), 0) AS today_in,
                       COALESCE(SUM(amount) FILTER (WHERE status = 'POSTED' AND payment_date = ? AND direction = 'OUT'), 0) AS today_out
                FROM payment_entries WHERE company_id = ? AND register_id IS NOT NULL
                GROUP BY register_id
                """, rs -> {
            stats.put(rs.getObject("register_id", UUID.class), new Stats(rs.getLong("docs"),
                    Amounts.scale(rs.getBigDecimal("today_in")), Amounts.scale(rs.getBigDecimal("today_out")),
                    rs.getDate("last_date").toLocalDate()));
        }, Date.valueOf(today), Date.valueOf(today), company);
        Map<UUID, CashReport> latest = new HashMap<>();
        @SuppressWarnings("unchecked")
        List<CashReport> lastReports = em.createNativeQuery("""
                SELECT DISTINCT ON (register_id) * FROM cash_reports WHERE company_id = :company
                ORDER BY register_id, period_from DESC
                """, CashReport.class).setParameter("company", company).getResultList();
        lastReports.forEach(c -> latest.put(c.getRegisterId(), c));
        Set<String> roles = TenantContext.current().map(CurrentUser::roles).orElse(Set.of());
        boolean operate = roles.stream().anyMatch(SettlementRoles.OPERATE_ROLES::contains);
        boolean manage = roles.stream().anyMatch(SettlementRoles.MANAGE_ROLES::contains);
        List<CashRegisterView> out = new ArrayList<>(rows.size());
        for (CashRegister r : rows) {
            Stats s = stats.getOrDefault(r.getId(), Stats.NONE);
            CashReport last = latest.get(r.getId());
            LocalDate openFrom = CashBook.openFrom(r, last);
            boolean active = CashRegister.ACTIVE.equals(r.getStatus());
            boolean periodOpen = last != null && CashReport.REOPENED.equals(last.getStatus())
                    || s.lastDocumentDate() != null && !s.lastDocumentDate().isBefore(openFrom);
            ReportRef ref = last == null ? null : new ReportRef(last.getId().toString(), last.getNumber(),
                    last.getPeriodFrom().toString(), last.getPeriodTo().toString(),
                    Amounts.str(last.getClosingBalance()), last.getStatus());
            out.add(new CashRegisterView(r.getId().toString(), r.getCode(), r.getName(), r.getStatus(),
                    r.getCurrency(), r.getOpeningDate().toString(), Amounts.str(r.getOpeningBalance()),
                    Amounts.str(r.getBalance()), openFrom.toString(), ref,
                    new DayTotals(Amounts.str(s.todayIn()), Amounts.str(s.todayOut())), s.documents(),
                    new RegisterActions(active && operate, active && manage,
                            active && manage && r.getBalance().signum() == 0 && !periodOpen,
                            active && manage && !openFrom.isAfter(today)), // closed through today: nothing to close
                    r.getNote()));
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------ validation

    private record Valid(String code, String name, LocalDate openingDate, BigDecimal openingBalance, String note) {
    }

    private Valid validate(CashRegisterInput in, boolean withCode) {
        if (in == null) {
            throw SettlementErrors.registerInvalid(List.of(new FieldViolation(null,
                    SettlementErrors.CASH_REGISTER_INVALID, "The request has no body")));
        }
        List<FieldViolation> v = new ArrayList<>();
        String code = in.code() == null ? null : in.code().trim();
        if (withCode && (code == null || !CODE.matcher(code).matches())) {
            v.add(violation("code", "1 to 6 characters A-Z or 0-9"));
        }
        String name = in.name() == null ? "" : in.name().trim();
        if (name.isEmpty() || name.length() > NAME_MAX) {
            v.add(violation("name", "1 to " + NAME_MAX + " characters"));
        }
        LocalDate today = book.today();
        if (in.openingDate() == null || in.openingDate().isBefore(MIN_DATE) || in.openingDate().isAfter(today)) {
            v.add(violation("openingDate", "A date between " + MIN_DATE + " and " + today));
        }
        BigDecimal opening = null;
        if (in.openingBalance() == null) {
            v.add(violation("openingBalance", "Required"));
        } else {
            opening = SettlementAmounts.signed(in.openingBalance(), "openingBalance"); // malformed text: 400
            if (opening.signum() < 0) {
                v.add(violation("openingBalance", "Must not be negative"));
            }
        }
        String note = in.note() == null || in.note().isBlank() ? null : in.note().trim();
        if (note != null && note.length() > NOTE_MAX) {
            v.add(violation("note", "At most " + NOTE_MAX + " characters"));
        }
        if (!v.isEmpty()) {
            throw SettlementErrors.registerInvalid(v);
        }
        return new Valid(code, name, in.openingDate(), opening, note);
    }

    /** The author's e-mail, or the user id when the token carries none (as payments and the audit log do). */
    private static String email(CurrentUser u) {
        return u.email() != null && !u.email().isBlank() ? u.email() : String.valueOf(u.userId());
    }

    private static FieldViolation violation(String field, String message) {
        return new FieldViolation(field, SettlementErrors.CASH_REGISTER_INVALID, message);
    }

    private static Map<String, Object> state(CashRegister r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", r.getCode());
        m.put("name", r.getName());
        m.put("openingDate", r.getOpeningDate().toString());
        m.put("openingBalance", Amounts.str(r.getOpeningBalance())); // nested in before/after: format here
        m.put("note", Objects.requireNonNullElse(r.getNote(), ""));
        return m;
    }
}
