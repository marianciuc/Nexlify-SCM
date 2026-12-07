package com.marianciuc.nexifly.billing.settlement.cash;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.util.SortedMap;
import java.util.TreeMap;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.settlement.SettlementErrors;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The open period and the balance rule of a cash register (spec §5.3, decision 12).
 *
 * <p>Open period: from the {@code period_from} of a {@code REOPENED} latest report, else the day after the latest
 * {@code CLOSED} report, else the register's {@code opening_date}; up to today (Europe/Warsaw). Its start balance is
 * the closing balance of the latest {@code CLOSED} report before it, else {@code opening_balance}. Closed periods are
 * immutable, so the balance rule only looks at the open one.
 */
@Component
@RequiredArgsConstructor
public class CashBook {

    private final CashReportRepository reports;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public LocalDate today() {
        return LocalDate.now(clock.withZone(NexlifyTime.ZONE));
    }

    public LocalDate openFrom(CashRegister r) {
        return openFrom(r, latest(r));
    }

    /** Decision 12 from the register and its latest report ({@code null} = none), for views built in batch. */
    public static LocalDate openFrom(CashRegister r, CashReport latest) {
        if (latest == null) {
            return r.getOpeningDate();
        }
        return CashReport.REOPENED.equals(latest.getStatus()) ? latest.getPeriodFrom() : latest.getPeriodTo().plusDays(1);
    }

    public BigDecimal openingOfOpenPeriod(CashRegister r) {
        CashReport latest = latest(r);
        return openingOfOpenPeriod(r, latest, openFrom(r, latest));
    }

    /** The register's latest report, closed or reopened ({@code null} = none). */
    public CashReport latest(CashRegister r) {
        return reports.findFirstByRegisterIdOrderByPeriodFromDesc(r.getId()).orElse(null);
    }

    /** {@link #openingOfOpenPeriod(CashRegister)} from the latest report already read ({@code null} = none). */
    public BigDecimal openingOfOpenPeriod(CashRegister r, CashReport latest) {
        return openingOfOpenPeriod(r, latest, openFrom(r, latest));
    }

    /**
     * From the latest report already read: none → {@code opening_balance}; CLOSED → its closing balance (it ends the
     * day before the open period); REOPENED → the latest CLOSED report before it (one query), else {@code opening_balance}.
     */
    private BigDecimal openingOfOpenPeriod(CashRegister r, CashReport latest, LocalDate from) {
        if (latest == null) {
            return r.getOpeningBalance();
        }
        if (CashReport.CLOSED.equals(latest.getStatus())) {
            return latest.getClosingBalance();
        }
        return reports.findFirstByRegisterIdAndStatusAndPeriodToBeforeOrderByPeriodToDesc(r.getId(), CashReport.CLOSED,
                        from)
                .map(CashReport::getClosingBalance)
                .orElse(r.getOpeningBalance());
    }

    /**
     * After today or before the opening date → 422 {@code CASH_DATE_INVALID}; before the open period → 409
     * {@code CASH_DATE_IN_CLOSED_PERIOD}.
     */
    public void requireDateInOpenPeriod(CashRegister r, LocalDate date) {
        LocalDate today = today();
        if (date.isAfter(today) || date.isBefore(r.getOpeningDate())) {
            throw SettlementErrors.cashDateInvalid(date, r.getOpeningDate(), today);
        }
        LocalDate from = openFrom(r);
        if (date.isBefore(from)) {
            throw SettlementErrors.cashDateInClosedPeriod(date, from);
        }
    }

    /**
     * Adds {@code signedDelta} (KP +, KW −; a cancel the opposite) on {@code date} to the register. The caller holds
     * the company lock, loaded {@code r} after taking it, and has not yet written the change itself: the daily turnover
     * is read from the posted rows in the database (one grouped query over the open period), the delta is added on its
     * day, and if any day would end below zero → 409 {@code CASH_INSUFFICIENT_FUNDS} naming the day and its balance.
     * Otherwise the cached {@code balance} moves through the versioned entity.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void apply(CashRegister r, LocalDate date, BigDecimal signedDelta) {
        CashReport latest = latest(r);
        LocalDate from = openFrom(r, latest);
        SortedMap<LocalDate, BigDecimal> net = new TreeMap<>();
        jdbc.query("""
                SELECT payment_date, SUM(CASE WHEN direction = 'IN' THEN amount ELSE -amount END) AS net
                FROM payment_entries
                WHERE register_id = ? AND status = 'POSTED' AND payment_date >= ?
                GROUP BY payment_date
                """, rs -> {
            net.put(rs.getDate("payment_date").toLocalDate(), rs.getBigDecimal("net"));
        }, r.getId(), Date.valueOf(from));
        net.merge(date, signedDelta, BigDecimal::add);
        CashDays.firstShortfall(openingOfOpenPeriod(r, latest, from), net).ifPresent(s -> {
            throw SettlementErrors.insufficientFunds(r.getCode(), s.day(), s.balance());
        });
        r.setBalance(Amounts.scale(r.getBalance().add(signedDelta)));
    }
}
