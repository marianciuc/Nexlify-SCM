package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import tools.jackson.databind.JsonNode;

/**
 * The dev seed {@code db/seed/R__billing_settlements_seed.sql} (Agro-Pol, spec §10) after the direct invoices seed it builds on:
 * it applies twice without a change, the money reconciles, the seeded numbers and balances are the documented ones and
 * the next documents continue the numbering. The seed's company is shared by other tests of the JVM, so its rows are
 * removed before and after each test here.
 */
@Isolated // the wipe below removes every Agro-Pol settlement row: no other IT class may run beside it
class SettlementSeedIT extends SettlementItBase {

    static final UUID AGRO_POL = UUID.fromString("00000000-0000-0000-0000-000000000020");
    static final String ZAL = "91600000-0000-0000-0000-000000000002";
    static final String K1 = "91700000-0000-0000-0000-000000000001";
    static final String RK = "91700000-0000-0000-0000-000000000031";
    static final String SKLEP = "91400000-0000-0000-0000-000000000002";
    static final String DOSTAWCA = "91400000-0000-0000-0000-000000000003";

    // the order of deletion: allocations first, the journal and registers, then the rest
    private static final String[] SETTLEMENT_TABLES = {"payment_allocations", "finance_audit", "cash_reports",
            "payment_entries", "cash_registers", "purchase_invoices", "settlement_sequences", "counterparty_snapshots"};

    @BeforeEach
    void agroPol() throws Exception {
        wipe();
        seller = AGRO_POL;
        jdbc.update("""
                INSERT INTO company_profiles (company_id, name, nip, address, iban, kyb_risk, kyb_verified, verified_at)
                VALUES (?, 'Agro-Pol S.A.', '7122903451', 'ul. Rolnicza 7, 70-001 Szczecin',
                        'PL84101010230000261395123456', 'LOW', true, now()) ON CONFLICT DO NOTHING""", AGRO_POL);
        today(LocalDate.of(2026, 12, 8));
        applyAll();
    }

    @AfterEach
    void cleanUp() {
        wipe();
    }

    private void wipe() {
        for (String table : SETTLEMENT_TABLES) {
            jdbc.update("DELETE FROM " + table + " WHERE company_id = ?", AGRO_POL);
        }
        String direct = "SELECT id FROM invoices WHERE issuer_company_id = ? AND source_type = 'SALES_ORDER'";
        jdbc.update("DELETE FROM invoice_advances WHERE invoice_id IN (" + direct + ") OR advance_invoice_id IN (" + direct
                + ")", AGRO_POL, AGRO_POL);
        jdbc.update("DELETE FROM invoice_rate_totals WHERE invoice_id IN (" + direct + ")", AGRO_POL);
        jdbc.update("DELETE FROM ksef_submissions WHERE invoice_id IN (" + direct + ")", AGRO_POL);
        jdbc.update("DELETE FROM invoices WHERE id IN (" + direct + ")", AGRO_POL);
    }

    private void apply(String file) throws Exception {
        try (var connection = jdbc.getDataSource().getConnection()) {
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/seed/" + file));
        }
    }

    private void applyAll() throws Exception {
        // not R__billing_demo_seed.sql: its marketplace rows of Agro-Pol would stay in the JVM-wide database and break
        // DirectSeedIT (which counts that company's invoices); the one thing both seeds need of it is the company profile
        apply("R__billing_direct_invoices_seed.sql");
        apply("R__billing_settlements_seed.sql");
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE company_id = ?", Integer.class, AGRO_POL);
    }

    private JsonNode getJson(String path) throws Exception {
        return body(send(get(BASE + path), null, FINANCE));
    }

    /** A snapshot of every row of the seed's tables, to compare two states. */
    private List<Map<String, Object>> state() {
        List<Map<String, Object>> all = new java.util.ArrayList<>();
        for (String table : SETTLEMENT_TABLES) {
            all.addAll(jdbc.queryForList("SELECT '" + table + "' AS t, * FROM " + table + " WHERE company_id = ? ORDER BY 2, 3",
                    AGRO_POL));
        }
        all.addAll(jdbc.queryForList("SELECT 'invoices' AS t, id, number, settled_amount FROM invoices WHERE issuer_company_id = ?"
                + " ORDER BY number", AGRO_POL));
        return all;
    }

    @Test
    void seedAppliesTwiceWithoutChange() throws Exception {
        List<Map<String, Object>> first = state();
        assertThat(count("payment_entries")).isEqualTo(4);
        assertThat(count("payment_allocations")).isEqualTo(2);
        assertThat(count("counterparty_snapshots")).isEqualTo(3);
        applyAll();
        assertThat(state()).isEqualTo(first);
        assertThat(count("finance_audit")).isEqualTo(9);
        assertThat(jdbc.queryForList("SELECT DISTINCT actor_email FROM finance_audit WHERE company_id = ?", String.class,
                AGRO_POL)).containsExactly("demo");
    }

    @Test
    void reconciliationIsEmpty() {
        assertThat(SettlementReconciliation.mismatches(jdbc)).isEmpty();
    }

    @Test
    void seededNumbersAndBalances() throws Exception {
        assertThat(paymentStatusOf(ZAL)).isEqualTo("PAID");
        JsonNode register = getJson("/cash-registers/" + K1);
        assertThat(register.get("code").asString()).isEqualTo("K1");
        assertThat(register.get("balance").asString()).isEqualTo("2650.00");
        JsonNode rk = getJson("/cash-reports/" + RK);
        assertThat(rk.get("number").asString()).isEqualTo("RK/K1/2026/001");
        assertThat(rk.get("closingBalance").asString()).isEqualTo("2650.00");

        JsonNode payable = getJson("/settlements/open-items?side=PAYABLE&counterpartyId=" + DOSTAWCA).get("content").get(0);
        assertThat(payable.get("number").asString()).isEqualTo("DR/11/2026/118");
        assertThat(payable.get("open").asString()).isEqualTo("3920.00");
        assertThat(payable.get("daysOverdue").asInt()).isPositive();

        // the numbering continues where the seed stopped
        LocalDate day = LocalDate.of(2026, 12, 8);
        JsonNode kp = paid(cash("IN", K1, "10.00", day));
        assertThat(kp.get("number").asString()).isEqualTo("KP/K1/2026/0002");
        Map<String, Object> transfer = cash("IN", K1, "20.00", day);
        transfer.put("method", "BANK_TRANSFER");
        transfer.remove("registerId");
        JsonNode pb = paid(transfer);
        assertThat(pb.get("number").asString()).isEqualTo("PB/2026/00003");
        JsonNode rk2 = body(send(post(BASE + "/cash-registers/{id}/reports", K1), Map.of("periodTo", day.toString()), FINANCE));
        assertThat(rk2.get("number").asString()).isEqualTo("RK/K1/2026/002");
        assertThat(rk2.get("openingBalance").asString()).isEqualTo("2650.00");
    }

    @Test
    void sklepNadmorskiOverpaymentIsAnException() throws Exception {
        JsonNode rows = getJson("/settlements/exceptions?size=100").get("content");
        JsonNode sklep = null;
        for (JsonNode row : rows) {
            if (SKLEP.equals(row.get("counterpartyId").asString())) {
                sklep = row;
            }
        }
        assertThat(sklep).as("exception of Sklep Nadmorski in " + rows).isNotNull();
        assertThat(sklep.get("type").asString()).isEqualTo("UNALLOCATED_PAYMENT");
        assertThat(sklep.get("documentNumber").asString()).isEqualTo("KP/K1/2026/0001");
        assertThat(sklep.get("amount").asString()).isEqualTo("800.00");
    }

    /** A stand that already holds PB/2026/00002 under another id: the seed's own payment and allocation are skipped, so its purchase invoice stays unpaid. */
    @Test
    void seedOverAnExistingPaymentNumberStaysConsistent() throws Exception {
        wipe();
        apply("R__billing_direct_invoices_seed.sql");
        jdbc.update("""
                INSERT INTO payment_entries (id, company_id, number, direction, method, purpose, amount, allocated_amount,
                    payment_date, party_name, description, status, created_at, created_by_email, version)
                VALUES ('11111111-0000-0000-0000-000000000001', ?, 'PB/2026/00002', 'OUT', 'BANK_TRANSFER', 'OTHER',
                    50.00, 0, DATE '2026-11-01', 'Manual', 'Existing', 'POSTED', now(), 'manual', 0)""", AGRO_POL);
        apply("R__billing_settlements_seed.sql");
        assertThat(jdbc.queryForObject("SELECT settled_amount FROM purchase_invoices WHERE number = 'DR/11/2026/118'",
                java.math.BigDecimal.class)).isEqualByComparingTo("0");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment_entries WHERE id = '91700000-0000-0000-0000-000000000014'",
                Integer.class)).isZero();
        assertThat(SettlementReconciliation.mismatches(jdbc)).isEmpty();
    }

    /** The stand's state left by the earlier seed (cached 1 000,00 and no allocation) is repaired by a re-run. */
    @Test
    void seedRepairsCachedAmountsWithoutAllocations() throws Exception {
        seedOverAnExistingPaymentNumberStaysConsistent();
        jdbc.update("UPDATE purchase_invoices SET settled_amount = 1000.00 WHERE number = 'DR/11/2026/118'");
        jdbc.update("UPDATE payment_entries SET allocated_amount = 1000.00 WHERE id = '91700000-0000-0000-0000-000000000011'");
        jdbc.update("DELETE FROM payment_allocations WHERE id = '91700000-0000-0000-0000-000000000021'");
        assertThat(SettlementReconciliation.mismatches(jdbc)).isNotEmpty();
        apply("R__billing_settlements_seed.sql");
        assertThat(SettlementReconciliation.mismatches(jdbc)).isEmpty();
    }
}
