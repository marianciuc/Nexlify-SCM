package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.settlement.AllocationOrigin;
import com.marianciuc.nexifly.billing.settlement.AllocationStatus;
import com.marianciuc.nexifly.billing.settlement.AllocationTargetType;
import com.marianciuc.nexifly.billing.settlement.CounterpartySnapshot;
import com.marianciuc.nexifly.billing.settlement.CounterpartySnapshotRepository;
import com.marianciuc.nexifly.billing.settlement.EntryStatus;
import com.marianciuc.nexifly.billing.settlement.FinanceAuditLog;
import com.marianciuc.nexifly.billing.settlement.PaymentAllocation;
import com.marianciuc.nexifly.billing.settlement.PaymentAllocationRepository;
import com.marianciuc.nexifly.billing.settlement.PaymentDirection;
import com.marianciuc.nexifly.billing.settlement.PaymentEntry;
import com.marianciuc.nexifly.billing.settlement.PaymentEntryRepository;
import com.marianciuc.nexifly.billing.settlement.PaymentMethod;
import com.marianciuc.nexifly.billing.settlement.PaymentPurpose;
import com.marianciuc.nexifly.billing.settlement.SettlementLock;
import com.marianciuc.nexifly.billing.settlement.SettlementNumbers;
import com.marianciuc.nexifly.billing.settlement.cash.CashRegister;
import com.marianciuc.nexifly.billing.settlement.cash.CashRegisterRepository;
import com.marianciuc.nexifly.billing.settlement.cash.CashReport;
import com.marianciuc.nexifly.billing.settlement.cash.CashReportRepository;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.IllegalTransactionStateException;

/** V7 on a real PostgreSQL: numbering, lock, constraints, entity mapping, audit log, reconciliation, statement counter. */
class SettlementSchemaIT extends SettlementItBase {

    @Autowired SettlementNumbers numbers;
    @Autowired SettlementLock lock;
    @Autowired FinanceAuditLog audit;
    @Autowired com.marianciuc.nexifly.billing.settlement.FinanceAuditRepository auditEntries;
    @Autowired PaymentEntryRepository payments;
    @Autowired PaymentAllocationRepository allocations;
    @Autowired CashRegisterRepository registers;
    @Autowired CashReportRepository reports;
    @Autowired CounterpartySnapshotRepository snapshots;
    @Autowired InvoiceRepository invoices;

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    String next(UUID company, String series, int year, int width) {
        return tx.execute(s -> numbers.next(company, series, year, width));
    }

    // ------------------------------------------------------------------------------------------ numbering

    @Test
    void numbersAreGaplessPerSeriesYearAndRollBack() {
        assertThat(next(seller, "KP/K1", 2026, SettlementNumbers.KP_WIDTH)).isEqualTo("KP/K1/2026/0001");
        assertThat(next(seller, "KP/K1", 2026, SettlementNumbers.KP_WIDTH)).isEqualTo("KP/K1/2026/0002");
        tx.executeWithoutResult(s -> {
            assertThat(numbers.next(seller, "KP/K1", 2026, SettlementNumbers.KP_WIDTH)).isEqualTo("KP/K1/2026/0003");
            s.setRollbackOnly();
        });
        assertThat(next(seller, "KP/K1", 2026, SettlementNumbers.KP_WIDTH)).isEqualTo("KP/K1/2026/0003");
    }

    @Test
    void seriesAndYearsAreIndependent() {
        assertThat(next(seller, "KP/K1", 2026, 4)).isEqualTo("KP/K1/2026/0001");
        assertThat(next(seller, "KW/K1", 2026, 4)).isEqualTo("KW/K1/2026/0001");
        assertThat(next(seller, "KP/K1", 2027, 4)).isEqualTo("KP/K1/2027/0001");
        assertThat(next(seller, "RK/K1", 2026, SettlementNumbers.RK_WIDTH)).isEqualTo("RK/K1/2026/001");
        assertThat(next(seller, "PB", 2026, SettlementNumbers.PB_WIDTH)).isEqualTo("PB/2026/00001");
        UUID other = UUID.randomUUID();
        assertThat(next(other, "KP/K1", 2026, 4)).isEqualTo("KP/K1/2026/0001");
        assertThat(next(seller, "KP/K1", 2026, 4)).isEqualTo("KP/K1/2026/0002");
    }

    @Test
    void numberingAndLockNeedATransaction() {
        assertThatThrownBy(() -> numbers.next(seller, "PB", 2026, 5)).isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> lock.lock(seller)).isInstanceOf(IllegalTransactionStateException.class);
    }


    @Test
    void firstNumbersOfABrandNewSeriesTakenConcurrentlyAreOneAndTwo() throws Exception {
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<String>> both = List.of(
                    pool.submit(() -> { go.await(); return next(seller, "KP/NEW", 2026, 4); }),
                    pool.submit(() -> { go.await(); return next(seller, "KP/NEW", 2026, 4); }));
            go.countDown();
            assertThat(List.of(both.get(0).get(15, TimeUnit.SECONDS), both.get(1).get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("KP/NEW/2026/0001", "KP/NEW/2026/0002");
        } finally {
            pool.shutdownNow();
        }
        assertThat(next(seller, "KP/NEW", 2026, 4)).isEqualTo("KP/NEW/2026/0003");
    }

    @Test
    void reconciliationChainToleratesAReopenedMiddleReportButNotAGap() {
        UUID reg = register("C1");
        try {
            reportAt(reg, "RK/C1/2026/001", "2026-01-01", "2026-01-31", "0", "0", "CLOSED");
            reportAt(reg, "RK/C1/2026/002", "2026-02-01", "2026-02-28", "0", "0", "REOPENED");
            assertThat(SettlementReconciliation.mismatches(jdbc)).isEmpty();
            jdbc.update("DELETE FROM cash_reports WHERE company_id = ?", seller);
            reportAt(reg, "RK/C1/2026/001", "2026-01-01", "2026-01-31", "0", "0", "CLOSED");
            reportAt(reg, "RK/C1/2026/003", "2026-03-01", "2026-03-31", "0", "0", "CLOSED");
            assertThat(SettlementReconciliation.mismatches(jdbc)).hasSize(1).first().asString()
                    .contains("RK/C1/2026/003").contains("does not follow");
        } finally {
            cleanCompany();
        }
    }

    /** M5 also checks document_count (posted and cancelled, decision 11) and the first report's start day. */
    @Test
    void reconciliationChecksDocumentCountAndFirstReportStart() {
        UUID reg = register("C2"); // opened 2026-01-01
        UUID kp = payment("KP/C2/2026/0001", "IN", "CASH", "OTHER", "10.00", reg, null, "wplata"); // dated 2026-03-10
        jdbc.update("UPDATE payment_entries SET status = 'CANCELLED' WHERE id = ?", kp); // totals stay 0, count is 1
        try {
            reportAt(reg, "RK/C2/2026/001", "2026-03-01", "2026-03-31", "0", "0", "CLOSED");
            assertThat(SettlementReconciliation.mismatches(jdbc))
                    .anyMatch(l -> l.startsWith("M5 report RK/C2/2026/001: document_count 0 but its period has 1"))
                    .anyMatch(l -> l.startsWith("M5 report RK/C2/2026/001: first report does not start on the register"
                            + " opening date"))
                    .hasSize(2);
            jdbc.update("UPDATE cash_reports SET period_from = DATE '2026-01-01', document_count = 1 WHERE register_id = ?",
                    reg);
            assertThat(SettlementReconciliation.mismatches(jdbc)).isEmpty();
        } finally {
            cleanCompany();
        }
    }

    void reportAt(UUID register, String number, String from, String to, String opening, String closing, String status) {
        jdbc.update("""
                INSERT INTO cash_reports (id, company_id, register_id, number, period_from, period_to, opening_balance,
                    total_in, total_out, closing_balance, document_count, status, closed_at)
                VALUES (?, ?, ?, ?, ?::date, ?::date, ?, 0, 0, ?, 0, ?, now())
                """, UUID.randomUUID(), seller, register, number, from, to, new BigDecimal(opening), new BigDecimal(closing), status);
    }

    @Test
    void reconciliationReportsAllocationsBetweenEntriesWithoutCounterparty() {
        UUID in = payment("PB/2026/00031", "IN", "OTHER", "OTHER", "10.00", null, null, "wplyw");
        UUID out = payment("PB/2026/00032", "OUT", "OTHER", "OTHER", "10.00", null, null, "zwrot");
        jdbc.update("""
                INSERT INTO payment_allocations (id, company_id, payment_id, target_type, target_payment_id, amount, origin)
                VALUES (?, ?, ?, 'PAYMENT', ?, 4.00, 'USER')
                """, UUID.randomUUID(), seller, in, out);
        jdbc.update("UPDATE payment_entries SET allocated_amount = 4.00 WHERE id IN (?, ?)", in, out);
        try {
            assertThat(SettlementReconciliation.mismatches(jdbc)).hasSize(1).first().asString()
                    .startsWith("M7 allocation of PB/2026/00031 to payment PB/2026/00032");
        } finally {
            cleanCompany();
        }
    }

    @Test
    void auditEntriesCannotBeUpdatedDeletedOrOversized() throws Exception {
        UUID entity = UUID.randomUUID();
        tx.executeWithoutResult(s -> audit.record(seller, FinanceAuditLog.PAYMENT_POSTED, FinanceAuditLog.PAYMENT, entity,
                "PB/2026/00001", java.util.Map.of("k", "v")));
        tx.executeWithoutResult(s -> {
            var e = auditEntries.findByCompanyIdAndEntityIdOrderByAtAsc(seller, entity).getFirst();
            e.setAction("TAMPERED");
            e.setDetails("{\"k\":\"tampered\"}");
        });
        assertThat(jdbc.queryForObject("SELECT action FROM finance_audit WHERE entity_id = ?", String.class, entity))
                .isEqualTo("PAYMENT_POSTED");
        assertThat(jdbc.queryForObject("SELECT details->>'k' FROM finance_audit WHERE entity_id = ?", String.class, entity))
                .isEqualTo("v");
        // no delete or update path on the repository
        for (var m : com.marianciuc.nexifly.billing.settlement.FinanceAuditRepository.class.getMethods()) {
            assertThat(m.getName()).doesNotStartWith("delete").doesNotStartWith("remove").doesNotContain("update");
        }
        assertThat(com.marianciuc.nexifly.billing.settlement.FinanceAuditRepository.class.getInterfaces())
                .containsExactly(org.springframework.data.repository.Repository.class);
        // an oversized payload is rejected, nothing stored
        UUID big = UUID.randomUUID();
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> audit.record(seller, FinanceAuditLog.PAYMENT_POSTED,
                FinanceAuditLog.PAYMENT, big, "PB/9", java.util.Map.of("note", "x".repeat(FinanceAuditLog.DETAILS_MAX)))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("exceed");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM finance_audit WHERE entity_id = ?", Integer.class, big)).isZero();
    }

    // ------------------------------------------------------------------------------------------ constraints

    UUID register(String code) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO cash_registers (id, company_id, code, name, opening_date, opening_balance, balance)
                VALUES (?, ?, ?, 'Kasa', DATE '2026-01-01', 0, 0)
                """, id, seller, code);
        return id;
    }

    /** One payment row; the baseline (bank transfer IN of 10.00 from a counterparty) is valid. */
    UUID payment(String number, String direction, String method, String purpose, String amount, UUID registerId,
                 UUID counterparty, String description) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO payment_entries (id, company_id, number, direction, method, purpose, amount, payment_date,
                    register_id, counterparty_id, description)
                VALUES (?, ?, ?, ?, ?, ?, ?, DATE '2026-03-10', ?, ?, ?)
                """, id, seller, number, direction, method, purpose, new BigDecimal(amount), registerId, counterparty, description);
        return id;
    }

    @Test
    void checkConstraintsHold() {
        UUID cp = UUID.randomUUID();
        UUID reg = register("K1");
        UUID ok = payment("PB/2026/00001", "IN", "BANK_TRANSFER", "COUNTERPARTY", "10.00", null, cp, null);
        payment("KP/K1/2026/0001", "IN", "CASH", "COUNTERPARTY", "5.00", reg, cp, null);
        jdbc.update("DELETE FROM payment_entries WHERE company_id = ? AND number = 'KP/K1/2026/0001'", seller);

        assertThatThrownBy(() -> payment("X/1", "IN", "BANK_TRANSFER", "COUNTERPARTY", "0", null, cp, null))
                .as("amount 0").isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("payment_entries_amount_check");
        assertThatThrownBy(() -> payment("X/2", "IN", "CASH", "COUNTERPARTY", "1.00", null, cp, null))
                .as("CASH without a register").isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("chk_pe_cash_register");
        assertThatThrownBy(() -> payment("X/3", "IN", "BANK_TRANSFER", "COUNTERPARTY", "1.00", null, null, null))
                .as("COUNTERPARTY without a counterparty").isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("chk_pe_counterparty");
        assertThatThrownBy(() -> payment("X/4", "IN", "CASH", "BANK_DEPOSIT", "1.00", reg, null, null))
                .as("BANK_DEPOSIT must be OUT").isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("chk_pe_deposit");
        assertThatThrownBy(() -> payment("X/5", "OUT", "CASH", "BANK_WITHDRAWAL", "1.00", reg, null, null))
                .as("BANK_WITHDRAWAL must be IN").isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("chk_pe_withdrawal");
        assertThatThrownBy(() -> payment("X/6", "OUT", "BANK_TRANSFER", "BANK_DEPOSIT", "1.00", null, null, null))
                .as("bank operations are cash").isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("chk_pe_bank_ops");
        assertThatThrownBy(() -> payment("X/7", "IN", "OTHER", "OTHER", "1.00", null, null, null))
                .as("OTHER needs a description").isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("chk_pe_other_text");
        payment("X/8", "IN", "OTHER", "OTHER", "1.00", null, null, "Zwrot kaucji");
        assertThatThrownBy(() -> payment("PB/2026/00001", "IN", "BANK_TRANSFER", "COUNTERPARTY", "1.00", null, cp, null))
                .as("duplicate number").isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uq_payment_entry_number");
        assertThatThrownBy(() -> jdbc.update("UPDATE payment_entries SET allocated_amount = 10.01 WHERE id = ?", ok))
                .as("allocated above amount").isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("chk_pe_allocated");
        assertThatThrownBy(() -> jdbc.update("UPDATE payment_entries SET status = 'CANCELLED', allocated_amount = 1 WHERE id = ?", ok))
                .as("cancelled with allocation").isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("chk_pe_cancelled_unallocated");

        // allocation naming two targets
        UUID invoice = DirectInvoiceRows.direct(jdbc, "DIRECT", seller, "FV/2026/03/" + UUID.randomUUID().toString().substring(0, 6),
                "100.00", Instant.now(), null);
        UUID other = payment("PB/2026/00002", "OUT", "BANK_TRANSFER", "COUNTERPARTY", "10.00", null, cp, null);
        assertThatThrownBy(() -> allocationRow(ok, invoice, other)).as("two targets")
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("chk_pa_target");
        assertThatThrownBy(() -> allocationRow(ok, null, null)).as("no target")
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("chk_pa_target");
        assertThatThrownBy(() -> allocationRow(ok, null, ok)).as("allocation to itself")
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("chk_pa_not_self");
        allocationRow(ok, invoice, null);
        jdbc.update("DELETE FROM payment_allocations WHERE company_id = ?", seller);

        // settled_amount only on direct and advance invoices
        UUID goods = DirectInvoiceRows.marketplace(jdbc, "GOODS", seller, UUID.randomUUID(),
                "FV/2026/03/" + UUID.randomUUID().toString().substring(0, 6), "100.00", Instant.now(), null, null);
        assertThatThrownBy(() -> jdbc.update("UPDATE invoices SET settled_amount = 1.00 WHERE id = ?", goods))
                .as("settled on GOODS").isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("chk_invoice_settled_kind");

        // cash report math
        assertThatThrownBy(() -> reportRow(reg, "RK/K1/2026/001", "0", "10.00", "0", "9.00"))
                .as("closing differs from opening + in - out").isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("chk_cr_math");
        reportRow(reg, "RK/K1/2026/001", "0", "10.00", "0", "10.00");
        cleanCompany();
    }

    /** Removes every settlement row of this test's (fresh) company, children first. */
    void cleanCompany() {
        jdbc.update("DELETE FROM payment_allocations WHERE company_id = ?", seller);
        jdbc.update("DELETE FROM cash_reports WHERE company_id = ?", seller);
        jdbc.update("DELETE FROM payment_entries WHERE company_id = ?", seller);
        jdbc.update("DELETE FROM cash_registers WHERE company_id = ?", seller);
    }

    void allocationRow(UUID payment, UUID invoice, UUID targetPayment) {
        String type = invoice != null && targetPayment == null ? "SALES_INVOICE" : targetPayment != null && invoice == null ? "PAYMENT" : "SALES_INVOICE";
        jdbc.update("""
                INSERT INTO payment_allocations (id, company_id, payment_id, target_type, invoice_id, target_payment_id, amount, origin)
                VALUES (?, ?, ?, ?, ?, ?, 1.00, 'USER')
                """, UUID.randomUUID(), seller, payment, type, invoice, targetPayment);
    }

    void reportRow(UUID register, String number, String opening, String in, String out, String closing) {
        jdbc.update("""
                INSERT INTO cash_reports (id, company_id, register_id, number, period_from, period_to, opening_balance,
                    total_in, total_out, closing_balance, document_count, status, closed_at)
                VALUES (?, ?, ?, ?, DATE '2026-03-01', DATE '2026-03-31', ?, ?, ?, ?, 0, 'CLOSED', now())
                """, UUID.randomUUID(), seller, register, number, new BigDecimal(opening), new BigDecimal(in),
                new BigDecimal(out), new BigDecimal(closing));
    }

    // ------------------------------------------------------------------------------------------ lock

    @Test
    void companyLockSerialises() throws Exception {
        UUID x = UUID.randomUUID();
        UUID y = UUID.randomUUID();
        CountDownLatch aHolds = new CountDownLatch(1);
        AtomicBoolean aStillHolding = new AtomicBoolean(true);
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            Future<?> a = pool.submit(() -> tx.executeWithoutResult(s -> {
                lock.lock(x);
                aHolds.countDown();
                sleep(1500);
                aStillHolding.set(false);
            }));
            assertThat(aHolds.await(10, TimeUnit.SECONDS)).isTrue();
            // a different company is not blocked while A still holds X
            Future<Boolean> otherCompany = pool.submit(() -> tx.execute(s -> {
                lock.lock(y);
                return aStillHolding.get();
            }));
            // the same company waits for A's commit
            Future<Boolean> sameCompany = pool.submit(() -> tx.execute(s -> {
                lock.lock(x);
                return aStillHolding.get();
            }));
            assertThat(otherCompany.get(10, TimeUnit.SECONDS)).as("Y acquired while A held X").isTrue();
            assertThat(sameCompany.get(10, TimeUnit.SECONDS)).as("X acquired while A still held it").isFalse();
            a.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ------------------------------------------------------------------------------------------ reconciliation

    @Test
    void reconciliationIsEmptyOnCleanDataAndNamesAPlantedMismatch() {
        assertThat(SettlementReconciliation.mismatches(jdbc)).isEmpty();
        UUID id = payment("PB/2026/00001", "IN", "BANK_TRANSFER", "COUNTERPARTY", "50.00", null, UUID.randomUUID(), null);
        jdbc.update("UPDATE payment_entries SET allocated_amount = 10.00 WHERE id = ?", id);
        try {
            assertThat(SettlementReconciliation.mismatches(jdbc)).hasSize(1).first().asString().contains("PB/2026/00001");
        } finally {
            jdbc.update("DELETE FROM payment_entries WHERE id = ?", id);
        }
        assertThat(SettlementReconciliation.mismatches(jdbc)).isEmpty();
    }

    @Test
    void reconciliationNamesEveryKindOfViolation() {
        UUID cp = UUID.randomUUID();
        UUID reg = register("Z1");
        jdbc.update("UPDATE cash_registers SET opening_date = DATE '2026-03-01' WHERE id = ?", reg);
        // a KW on an empty register (balance cache also wrong)
        payment("KW/Z1/2026/0001", "OUT", "CASH", "COUNTERPARTY", "20.00", reg, cp, null);
        UUID invoice = DirectInvoiceRows.direct(jdbc, "DIRECT", seller, "FV/2026/03/90001", "100.00", Instant.now(), null);
        jdbc.update("UPDATE invoices SET settled_amount = 150.00 WHERE id = ?", invoice);
        UUID paid = payment("PB/2026/00007", "IN", "BANK_TRANSFER", "COUNTERPARTY", "30.00", null, UUID.randomUUID(), null);
        jdbc.update("INSERT INTO payment_allocations (id, company_id, payment_id, target_type, invoice_id, amount, origin) "
                + "VALUES (?, ?, ?, 'SALES_INVOICE', ?, 30.00, 'USER')", UUID.randomUUID(), seller, paid, invoice);
        reportRow(reg, "RK/Z1/2026/001", "5.00", "1.00", "0", "6.00");
        try {
            List<String> found = SettlementReconciliation.mismatches(jdbc);
            assertThat(found).anyMatch(l -> l.startsWith("M1 invoice FV/2026/03/90001"))
                    .anyMatch(l -> l.startsWith("M3 invoice FV/2026/03/90001"))
                    .anyMatch(l -> l.startsWith("M3 payment PB/2026/00007"))
                    .anyMatch(l -> l.startsWith("M4 register Z1: balance"))
                    .anyMatch(l -> l.startsWith("M4 register Z1: negative balance"))
                    .anyMatch(l -> l.startsWith("M5 report RK/Z1/2026/001: totals"))
                    .anyMatch(l -> l.contains("RK/Z1/2026/001") && l.contains("first report"))
                    .anyMatch(l -> l.startsWith("M7 allocation of PB/2026/00007 to invoice FV/2026/03/90001"));
            jdbc.update("UPDATE payment_entries SET status = 'CANCELLED' WHERE id = ?", paid);
            assertThat(SettlementReconciliation.mismatches(jdbc))
                    .anyMatch(l -> l.startsWith("M2 payment PB/2026/00007: cancelled"));
        } finally {
            cleanCompany();
            jdbc.update("DELETE FROM invoices WHERE id = ?", invoice);
        }
        assertThat(SettlementReconciliation.mismatches(jdbc)).isEmpty();
    }

    // ------------------------------------------------------------------------------------------ statement counter

    @Test
    void statementCounterCountsStatements() {
        assertThat(statements.count(() -> { })).isZero();
        assertThat(statements.count(() -> jdbc.queryForObject("SELECT 1", Integer.class))).isEqualTo(1);
        assertThat(statements.count(() -> {
            jdbc.queryForObject("SELECT 1", Integer.class);
            jdbc.queryForObject("SELECT ?", Integer.class, 2);
            jdbc.queryForList("SELECT 3");
        })).isEqualTo(3);
    }

    // ------------------------------------------------------------------------------------------ model

    @Test
    void entitiesMapToTheSchema() {
        UUID cp = UUID.randomUUID();
        CashRegister r = new CashRegister();
        r.setId(UUID.randomUUID());
        r.setCompanyId(seller);
        r.setCode("M1");
        r.setName("Kasa glowna");
        r.setOpeningDate(LocalDate.of(2026, 1, 1));
        r.setOpeningBalance(new BigDecimal("100.00"));
        r.setBalance(new BigDecimal("100.00"));
        r.setCreatedAt(Instant.now());
        registers.save(r);
        CashRegister readRegister = registers.findById(r.getId()).orElseThrow();
        assertThat(readRegister.getStatus()).isEqualTo(CashRegister.ACTIVE);
        assertThat(readRegister.getCurrency()).isEqualTo("PLN");

        PaymentEntry p = new PaymentEntry();
        p.setId(UUID.randomUUID());
        p.setCompanyId(seller);
        p.setNumber("KP/M1/2026/0001");
        p.setDirection(PaymentDirection.IN);
        p.setMethod(PaymentMethod.CASH);
        p.setPurpose(PaymentPurpose.COUNTERPARTY);
        p.setAmount(new BigDecimal("40.00"));
        p.setPaymentDate(LocalDate.of(2026, 3, 10));
        p.setRegisterId(r.getId());
        p.setCounterpartyId(cp);
        p.setCreatedAt(Instant.now());
        payments.save(p);
        r.setBalance(new BigDecimal("140.00"));
        registers.save(r);
        PaymentEntry readPayment = payments.findById(p.getId()).orElseThrow();
        assertThat(readPayment.getStatus()).isEqualTo(EntryStatus.POSTED);
        assertThat(readPayment.getAllocatedAmount()).isEqualByComparingTo("0");
        assertThat(readPayment.unallocated()).isEqualByComparingTo("40.00");

        UUID invoiceId = DirectInvoiceRows.direct(jdbc, "DIRECT", seller, "FV/2026/03/80001", "40.00", Instant.now(), null);
        jdbc.update("UPDATE invoices SET buyer_counterparty_id = ? WHERE id = ?", cp, invoiceId);
        tx.executeWithoutResult(s -> {
            Invoice inv = invoices.findById(invoiceId).orElseThrow();
            assertThat(inv.getSettled()).isEqualByComparingTo("0");
            inv.setSettled(new BigDecimal("25.00"));
            invoices.save(inv);
            PaymentEntry pe = payments.findById(p.getId()).orElseThrow();
            pe.setAllocatedAmount(new BigDecimal("25.00"));
            PaymentAllocation a = new PaymentAllocation();
            a.setId(UUID.randomUUID());
            a.setCompanyId(seller);
            a.setPaymentId(p.getId());
            a.setTargetType(AllocationTargetType.SALES_INVOICE);
            a.setInvoiceId(invoiceId);
            a.setAmount(new BigDecimal("25.00"));
            a.setOrigin(AllocationOrigin.USER);
            a.setCreatedAt(Instant.now());
            allocations.save(a);
        });
        assertThat(jdbc.queryForObject("SELECT settled_amount FROM invoices WHERE id = ?", BigDecimal.class, invoiceId))
                .isEqualByComparingTo("25.00");
        PaymentAllocation readAllocation = allocations.findAll().stream().filter(x -> x.getCompanyId().equals(seller))
                .findFirst().orElseThrow();
        assertThat(readAllocation.getStatus()).isEqualTo(AllocationStatus.LIVE);
        assertThat(readAllocation.getOrigin()).isEqualTo(AllocationOrigin.USER);
        assertThat(readAllocation.getReleasedAt()).isNull();
        assertThat(SettlementReconciliation.mismatches(jdbc)).isEmpty();

        CashReport report = new CashReport();
        report.setId(UUID.randomUUID());
        report.setCompanyId(seller);
        report.setRegisterId(r.getId());
        report.setNumber("RK/M1/2026/001");
        report.setPeriodFrom(LocalDate.of(2026, 1, 1));
        report.setPeriodTo(LocalDate.of(2026, 3, 31));
        report.setOpeningBalance(new BigDecimal("100.00"));
        report.setTotalIn(new BigDecimal("40.00"));
        report.setTotalOut(new BigDecimal("0.00"));
        report.setClosingBalance(new BigDecimal("140.00"));
        report.setDocumentCount(1);
        report.setClosedAt(Instant.now());
        reports.save(report);
        assertThat(reports.findById(report.getId()).orElseThrow().getStatus()).isEqualTo(CashReport.CLOSED);
        assertThat(SettlementReconciliation.mismatches(jdbc)).isEmpty();

        CounterpartySnapshot snap = new CounterpartySnapshot();
        snap.setCompanyId(seller);
        snap.setCounterpartyId(cp);
        snap.setName("Hurtownia Baltyk");
        snap.setNip("5833012343");
        snap.setCustomer(true);
        snap.setStatus("ACTIVE");
        snap.setRefreshedAt(Instant.now());
        snapshots.save(snap);
        snap.setName("Hurtownia Baltyk sp. z o.o.");
        snapshots.save(snap);
        CounterpartySnapshot readSnap = snapshots.findById(new CounterpartySnapshot.Key(seller, cp)).orElseThrow();
        assertThat(readSnap.getName()).isEqualTo("Hurtownia Baltyk sp. z o.o.");
        assertThat(readSnap.isCustomer()).isTrue();
        assertThat(readSnap.isSupplier()).isFalse();
        assertThat(snapshots.findAll().stream().filter(x -> x.getCompanyId().equals(seller))).hasSize(1);

        // clean up the rows the reconciliation reads (the base class checks after every test, and they are consistent,
        // but other tests of the class share the database)
        cleanCompany();
        jdbc.update("DELETE FROM invoices WHERE id = ?", invoiceId);
    }

    // ------------------------------------------------------------------------------------------ audit

    @Test
    void auditLogWritesActorAndDetailsInTheCallersTransaction() {
        UUID entity = UUID.randomUUID();
        assertThatThrownBy(() -> audit.record(seller, "PAYMENT_POSTED", "PAYMENT", entity, "PB/1", null))
                .isInstanceOf(IllegalTransactionStateException.class);

        tx.executeWithoutResult(s -> audit.record(seller, FinanceAuditLog.PAYMENT_POSTED, FinanceAuditLog.PAYMENT, entity,
                "PB/2026/00001", java.util.Map.of("amount", new BigDecimal("10"), "method", "BANK_TRANSFER")));
        var row = jdbc.queryForMap("SELECT actor_id, actor_email, action, entity_type, entity_number, details->>'amount' AS amount, "
                + "details->>'method' AS method FROM finance_audit WHERE entity_id = ?", entity);
        assertThat(row.get("actor_email")).isEqualTo("system");
        assertThat(row.get("actor_id")).isNull();
        assertThat(row.get("action")).isEqualTo("PAYMENT_POSTED");
        assertThat(row.get("entity_type")).isEqualTo("PAYMENT");
        assertThat(row.get("entity_number")).isEqualTo("PB/2026/00001");
        assertThat(row.get("amount")).isEqualTo("10.00");
        assertThat(row.get("method")).isEqualTo("BANK_TRANSFER");

        // rolled back with the caller
        UUID rolledBack = UUID.randomUUID();
        tx.executeWithoutResult(s -> {
            audit.record(seller, FinanceAuditLog.PAYMENT_CANCELLED, FinanceAuditLog.PAYMENT, rolledBack, "PB/2", null);
            s.setRollbackOnly();
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM finance_audit WHERE entity_id = ?", Integer.class, rolledBack)).isZero();

        // actor from the request
        UUID userId = UUID.randomUUID();
        authenticate(new CurrentUser(userId, seller, Set.of("COMPANY_FINANCE"), Set.of(), "ola@agro-pol.example"));
        tx.executeWithoutResult(s -> audit.record(seller, FinanceAuditLog.PAYMENT_CANCELLED, FinanceAuditLog.PAYMENT, entity,
                "PB/2026/00001", null));
        authenticate(new CurrentUser(userId, seller, Set.of("COMPANY_FINANCE"), Set.of(), null));
        tx.executeWithoutResult(s -> audit.record(seller, FinanceAuditLog.ALLOCATION_CREATED, FinanceAuditLog.ALLOCATION, entity,
                null, java.util.Map.of()));
        List<String> emails = jdbc.queryForList("SELECT actor_email FROM finance_audit WHERE entity_id = ? AND actor_id = ? ",
                String.class, entity, userId);
        assertThat(emails).containsExactlyInAnyOrder("ola@agro-pol.example", userId.toString());
        assertThat(jdbc.queryForObject("SELECT details::text FROM finance_audit WHERE entity_id = ? AND action = 'PAYMENT_CANCELLED'",
                String.class, entity)).isEqualTo("{}");
    }

    static void authenticate(CurrentUser user) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }
}
