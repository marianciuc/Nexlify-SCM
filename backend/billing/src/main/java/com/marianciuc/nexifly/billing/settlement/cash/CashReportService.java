package com.marianciuc.nexifly.billing.settlement.cash;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.settlement.EntryStatus;
import com.marianciuc.nexifly.billing.settlement.FinanceAuditLog;
import com.marianciuc.nexifly.billing.settlement.PaymentDirection;
import com.marianciuc.nexifly.billing.settlement.PaymentEntry;
import com.marianciuc.nexifly.billing.settlement.PaymentEntryRepository;
import com.marianciuc.nexifly.billing.settlement.PaymentViews;
import com.marianciuc.nexifly.billing.settlement.SettlementAmounts;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.CashReportView;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.CloseReportInput;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.ReasonInput;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.ReportActions;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.ReportLine;
import com.marianciuc.nexifly.billing.settlement.SettlementErrors;
import com.marianciuc.nexifly.billing.settlement.SettlementLock;
import com.marianciuc.nexifly.billing.settlement.SettlementNumbers;
import com.marianciuc.nexifly.billing.settlement.SettlementRoles;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.web.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Cash reports, raport kasowy (spec §5.5, decisions 11 and 12). Closing snapshots the open period up to a chosen day:
 * opening balance (the start balance of the open period), totals of the posted documents, closing balance and the
 * number of documents (posted and cancelled, what the report prints). A {@code REOPENED} latest report is closed again
 * in place: same row, same number, new {@code periodTo} and totals, version + 1. Writes take the company lock first,
 * so a back-dated document and a close never interleave.
 */
@Service
@RequiredArgsConstructor
public class CashReportService {

    private final CashReportRepository reports;
    private final CashRegisterRepository registers;
    private final PaymentEntryRepository entries;
    private final CashBook book;
    private final SettlementLock lock;
    private final SettlementNumbers numbers;
    private final FinanceAuditLog audit;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    /** Totals of a register's documents dated in a period. */
    private record Totals(BigDecimal in, BigDecimal out, int documents) {
    }

    /**
     * Closes the open period of register {@code registerId} through {@code periodTo}: in {@code [openFrom, today]}
     * else 422 {@code CASH_REPORT_PERIOD_INVALID}; missing → 400. Archived register → 409 {@code CASH_REGISTER_ARCHIVED}.
     * A new report takes {@code RK/{code}/{year of periodTo}/NNN}; a reopened one keeps its number. Audit
     * {@code REPORT_CLOSED}.
     */
    @Transactional
    public CashReportView close(UUID registerId, CloseReportInput in) {
        UUID company = TenantContext.requireCompanyId();
        LocalDate periodTo = in == null ? null : in.periodTo();
        if (periodTo == null) {
            throw new BadRequestException("periodTo is required");
        }
        lock.lock(company);
        CashRegister r = requireRegister(company, registerId);
        if (CashRegister.ARCHIVED.equals(r.getStatus())) {
            throw SettlementErrors.registerArchived(r.getCode());
        }
        CashReport latest = book.latest(r);
        LocalDate from = CashBook.openFrom(r, latest);
        LocalDate today = book.today();
        if (periodTo.isBefore(from) || periodTo.isAfter(today)) {
            throw SettlementErrors.reportPeriodInvalid(periodTo, from, today);
        }
        BigDecimal opening = book.openingOfOpenPeriod(r, latest);
        Totals t = totals(r.getId(), from, periodTo);
        boolean reclose = latest != null && CashReport.REOPENED.equals(latest.getStatus());
        CashReport c;
        if (reclose) {
            c = latest;
        } else {
            c = new CashReport();
            c.setId(UUID.randomUUID());
            c.setCompanyId(company);
            c.setRegisterId(r.getId());
            c.setNumber(numbers.next(company, SettlementNumbers.rk(r.getCode()), periodTo.getYear(),
                    SettlementNumbers.RK_WIDTH));
            c.setPeriodFrom(from);
        }
        c.setPeriodTo(periodTo);
        c.setOpeningBalance(Amounts.scale(opening));
        c.setTotalIn(t.in());
        c.setTotalOut(t.out());
        c.setClosingBalance(Amounts.scale(opening.add(t.in()).subtract(t.out())));
        c.setDocumentCount(t.documents());
        c.setStatus(CashReport.CLOSED);
        c.setClosedAt(clock.instant());
        c.setClosedBy(null);
        c.setClosedByEmail(null);
        TenantContext.current().ifPresent(u -> {
            c.setClosedBy(u.userId());
            c.setClosedByEmail(email(u));
        });
        reports.saveAndFlush(c);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("registerCode", r.getCode());
        details.put("periodFrom", c.getPeriodFrom().toString());
        details.put("periodTo", c.getPeriodTo().toString());
        details.put("openingBalance", c.getOpeningBalance());
        details.put("totalIn", c.getTotalIn());
        details.put("totalOut", c.getTotalOut());
        details.put("closingBalance", c.getClosingBalance());
        details.put("documentCount", c.getDocumentCount());
        details.put("reclosed", reclose);
        audit.record(company, FinanceAuditLog.REPORT_CLOSED, FinanceAuditLog.CASH_REPORT, c.getId(), c.getNumber(),
                details);
        return view(c, r, true, true);
    }

    /**
     * Reopens the register's latest report (reason required, 400): status {@code REOPENED}, its period is open again.
     * Not the latest, or already reopened → 409 {@code CASH_REPORT_NOT_LATEST}. Audit {@code REPORT_REOPENED}.
     */
    @Transactional
    public CashReportView reopen(UUID reportId, ReasonInput in) {
        String reason = SettlementAmounts.reason(in == null ? null : in.reason());
        UUID company = TenantContext.requireCompanyId();
        lock.lock(company);
        CashReport c = requireReport(company, reportId);
        CashRegister r = registers.findById(c.getRegisterId()).orElseThrow();
        CashReport latest = book.latest(r);
        if (latest == null || !latest.getId().equals(c.getId())) {
            throw SettlementErrors.reportNotLatest(c.getNumber(), "a later report "
                    + (latest == null ? "" : latest.getNumber() + " ") + "exists");
        }
        if (CashReport.REOPENED.equals(c.getStatus())) {
            throw SettlementErrors.reportNotLatest(c.getNumber(), "it is already reopened; close it first");
        }
        if (CashRegister.ARCHIVED.equals(r.getStatus())) {
            throw SettlementErrors.registerArchived(r.getCode());
        }
        c.setStatus(CashReport.REOPENED);
        c.setReopenedAt(clock.instant());
        c.setReopenReason(reason);
        c.setReopenedBy(null);
        c.setReopenedByEmail(null);
        TenantContext.current().ifPresent(u -> {
            c.setReopenedBy(u.userId());
            c.setReopenedByEmail(email(u));
        });
        reports.saveAndFlush(c);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("registerCode", r.getCode());
        details.put("periodFrom", c.getPeriodFrom().toString());
        details.put("periodTo", c.getPeriodTo().toString());
        details.put("closingBalance", c.getClosingBalance());
        details.put("reason", reason);
        audit.record(company, FinanceAuditLog.REPORT_REOPENED, FinanceAuditLog.CASH_REPORT, c.getId(), c.getNumber(),
                details);
        return view(c, r, true, true);
    }

    /** A report with its lines (date, then number; running balance from its opening balance). */
    @Transactional(readOnly = true)
    public CashReportView get(UUID reportId) {
        UUID company = TenantContext.requireCompanyId();
        CashReport c = requireReport(company, reportId);
        CashRegister r = registers.findById(c.getRegisterId()).orElseThrow();
        CashReport latest = book.latest(r);
        return view(c, r, latest != null && latest.getId().equals(c.getId()), true);
    }

    /** The register's reports, newest period first, without lines. */
    @Transactional(readOnly = true)
    public PageResponse<CashReportView> list(UUID registerId, Pageable p) {
        UUID company = TenantContext.requireCompanyId();
        CashRegister r = requireRegister(company, registerId);
        Page<CashReport> page = reports.findByRegisterIdOrderByPeriodFromDesc(r.getId(), p);
        CashReport latest = book.latest(r);
        UUID latestId = latest == null ? null : latest.getId();
        List<CashReportView> rows = page.getContent().stream()
                .map(c -> view(c, r, c.getId().equals(latestId), false)).toList();
        return PageResponse.of(rows, p.getPageNumber(), p.getPageSize(), page.getTotalElements());
    }

    // ------------------------------------------------------------------------------------------ internals

    private Totals totals(UUID registerId, LocalDate from, LocalDate to) {
        return jdbc.queryForObject("""
                SELECT COALESCE(SUM(amount) FILTER (WHERE status = 'POSTED' AND direction = 'IN'), 0) AS total_in,
                       COALESCE(SUM(amount) FILTER (WHERE status = 'POSTED' AND direction = 'OUT'), 0) AS total_out,
                       count(*) AS docs
                FROM payment_entries WHERE register_id = ? AND payment_date BETWEEN ? AND ?
                """, (rs, i) -> new Totals(Amounts.scale(rs.getBigDecimal("total_in")),
                Amounts.scale(rs.getBigDecimal("total_out")), rs.getInt("docs")),
                registerId, Date.valueOf(from), Date.valueOf(to));
    }

    private CashReportView view(CashReport c, CashRegister r, boolean latest, boolean withLines) {
        Set<String> roles = TenantContext.current().map(CurrentUser::roles).orElse(Set.of());
        boolean reopen = roles.stream().anyMatch(SettlementRoles.REOPEN_ROLES::contains);
        boolean canReopen = reopen && latest && CashReport.CLOSED.equals(c.getStatus())
                && CashRegister.ACTIVE.equals(r.getStatus());
        return new CashReportView(c.getId().toString(), c.getNumber(), r.getId().toString(), r.getCode(), r.getName(),
                c.getPeriodFrom().toString(), c.getPeriodTo().toString(), Amounts.str(c.getOpeningBalance()),
                Amounts.str(c.getTotalIn()), Amounts.str(c.getTotalOut()), Amounts.str(c.getClosingBalance()),
                c.getDocumentCount(), c.getStatus(), str(c.getClosedAt()), c.getClosedByEmail(),
                str(c.getReopenedAt()), c.getReopenedByEmail(), c.getReopenReason(), new ReportActions(canReopen),
                withLines ? lines(c) : null);
    }

    private List<ReportLine> lines(CashReport c) {
        List<PaymentEntry> docs = entries.findByRegisterIdAndPaymentDateBetweenOrderByPaymentDateAscNumberAsc(
                c.getRegisterId(), c.getPeriodFrom(), c.getPeriodTo());
        List<ReportLine> out = new ArrayList<>(docs.size());
        BigDecimal balance = c.getOpeningBalance();
        for (PaymentEntry e : docs) {
            boolean cancelled = e.getStatus() != EntryStatus.POSTED;
            boolean in = e.getDirection() == PaymentDirection.IN;
            if (!cancelled) {
                balance = in ? balance.add(e.getAmount()) : balance.subtract(e.getAmount());
            }
            String party = e.getCounterpartyName() != null ? e.getCounterpartyName() : e.getPartyName();
            out.add(new ReportLine(e.getId().toString(), e.getPaymentDate().toString(), e.getNumber(),
                    PaymentViews.docType(e), party, e.getDescription(),
                    cancelled || !in ? null : Amounts.str(e.getAmount()),
                    cancelled || in ? null : Amounts.str(e.getAmount()),
                    Amounts.str(balance), cancelled));
        }
        return out;
    }

    private CashRegister requireRegister(UUID company, UUID id) {
        return registers.findByIdAndCompanyId(id, company)
                .orElseThrow(() -> new NotFoundException("Cash register " + id));
    }

    private CashReport requireReport(UUID company, UUID id) {
        return reports.findByIdAndCompanyId(id, company).orElseThrow(() -> new NotFoundException("Cash report " + id));
    }

    private static String email(CurrentUser u) {
        return u.email() != null && !u.email().isBlank() ? u.email() : String.valueOf(u.userId());
    }

    private static String str(Instant at) {
        return at == null ? null : at.toString();
    }
}
