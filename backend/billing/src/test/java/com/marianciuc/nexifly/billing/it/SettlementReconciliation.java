package com.marianciuc.nexifly.billing.it;

import java.util.ArrayList;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Recomputes the money invariants of WS-4 (spec §5.2, M1-M7) from the tables and names every violation by document
 * number. Run after each settlement integration test; an empty list means every cached amount equals what its rows say.
 */
final class SettlementReconciliation {

    private SettlementReconciliation() {
    }

    static List<String> mismatches(JdbcTemplate jdbc) {
        List<String> out = new ArrayList<>();
        m1(jdbc, out);
        m2(jdbc, out);
        m3(jdbc, out);
        m4(jdbc, out);
        m5(jdbc, out);
        m7(jdbc, out);
        return out;
    }

    /** M1: an item's settled amount lies between 0 and what is payable. */
    private static void m1(JdbcTemplate jdbc, List<String> out) {
        out.addAll(jdbc.queryForList("""
                SELECT 'M1 invoice ' || number || ': settled ' || settled_amount || ' outside payable ' || (gross_amount - credited_amount)
                FROM invoices
                WHERE kind IN ('DIRECT','ADVANCE') AND status <> 'CANCELLED'
                  AND settled_amount NOT BETWEEN LEAST(0, gross_amount - credited_amount) AND GREATEST(0, gross_amount - credited_amount)
                """, String.class));
        if (purchaseInvoicesExist(jdbc)) {
            out.addAll(jdbc.queryForList("""
                    SELECT 'M1 purchase invoice ' || number || ': settled ' || settled_amount || ' outside payable ' || (gross + adjustments_amount)
                    FROM purchase_invoices
                    WHERE kind = 'INVOICE' AND status = 'REGISTERED'
                      AND settled_amount NOT BETWEEN LEAST(0, gross + adjustments_amount) AND GREATEST(0, gross + adjustments_amount)
                    """, String.class));
            // M8: the cached adjustments are the sum of the live corrections; a cancelled invoice holds no money
            out.addAll(jdbc.queryForList("""
                    SELECT 'M8 purchase invoice ' || i.number || ': adjustments ' || i.adjustments_amount
                           || ' but its live corrections give ' || COALESCE(c.v, 0)
                    FROM purchase_invoices i
                    LEFT JOIN (SELECT corrects_id, SUM(gross) v FROM purchase_invoices
                               WHERE kind = 'CORRECTION' AND status = 'REGISTERED' GROUP BY corrects_id) c ON c.corrects_id = i.id
                    WHERE i.kind = 'INVOICE' AND i.adjustments_amount <> COALESCE(c.v, 0)
                    """, String.class));
            out.addAll(jdbc.queryForList("""
                    SELECT 'M8 purchase invoice ' || i.number || ': cancelled but settled ' || i.settled_amount
                           || ' or has a live allocation'
                    FROM purchase_invoices i
                    WHERE i.status = 'CANCELLED' AND (i.settled_amount <> 0 OR EXISTS (
                        SELECT 1 FROM payment_allocations a WHERE a.purchase_invoice_id = i.id AND a.status = 'LIVE'))
                    """, String.class));
        }
    }

    /** M2: 0 <= allocated <= amount; a cancelled payment has no live allocation. */
    private static void m2(JdbcTemplate jdbc, List<String> out) {
        out.addAll(jdbc.queryForList("""
                SELECT 'M2 payment ' || number || ': allocated ' || allocated_amount || ' outside 0..' || amount
                FROM payment_entries WHERE allocated_amount < 0 OR allocated_amount > amount
                """, String.class));
        out.addAll(jdbc.queryForList("""
                SELECT 'M2 payment ' || p.number || ': cancelled but allocated ' || p.allocated_amount || ' or has a live allocation'
                FROM payment_entries p
                WHERE p.status = 'CANCELLED' AND (p.allocated_amount <> 0 OR EXISTS (
                    SELECT 1 FROM payment_allocations a
                    WHERE a.status = 'LIVE' AND (a.payment_id = p.id OR a.target_payment_id = p.id)))
                """, String.class));
    }

    /** M3: cached settled and allocated amounts equal the signed sums of live allocations. */
    private static void m3(JdbcTemplate jdbc, List<String> out) {
        out.addAll(jdbc.queryForList("""
                SELECT 'M3 invoice ' || i.number || ': settled ' || i.settled_amount || ' but live allocations give ' || COALESCE(s.v, 0)
                FROM invoices i
                LEFT JOIN (SELECT a.invoice_id, SUM(CASE WHEN p.direction = 'IN' THEN a.amount ELSE -a.amount END) v
                           FROM payment_allocations a JOIN payment_entries p ON p.id = a.payment_id
                           WHERE a.status = 'LIVE' AND a.invoice_id IS NOT NULL GROUP BY a.invoice_id) s ON s.invoice_id = i.id
                WHERE i.settled_amount <> COALESCE(s.v, 0)
                """, String.class));
        if (purchaseInvoicesExist(jdbc)) {
            out.addAll(jdbc.queryForList("""
                    SELECT 'M3 purchase invoice ' || i.number || ': settled ' || i.settled_amount || ' but live allocations give ' || COALESCE(s.v, 0)
                    FROM purchase_invoices i
                    LEFT JOIN (SELECT a.purchase_invoice_id, SUM(CASE WHEN p.direction = 'OUT' THEN a.amount ELSE -a.amount END) v
                               FROM payment_allocations a JOIN payment_entries p ON p.id = a.payment_id
                               WHERE a.status = 'LIVE' AND a.purchase_invoice_id IS NOT NULL GROUP BY a.purchase_invoice_id) s
                      ON s.purchase_invoice_id = i.id
                    WHERE i.settled_amount <> COALESCE(s.v, 0)
                    """, String.class));
        }
        out.addAll(jdbc.queryForList("""
                SELECT 'M3 payment ' || p.number || ': allocated ' || p.allocated_amount || ' but live allocations give '
                       || (COALESCE((SELECT SUM(a.amount) FROM payment_allocations a WHERE a.status = 'LIVE' AND a.payment_id = p.id), 0)
                         + COALESCE((SELECT SUM(a.amount) FROM payment_allocations a WHERE a.status = 'LIVE' AND a.target_payment_id = p.id), 0))
                FROM payment_entries p
                WHERE p.allocated_amount <> COALESCE((SELECT SUM(a.amount) FROM payment_allocations a WHERE a.status = 'LIVE' AND a.payment_id = p.id), 0)
                                          + COALESCE((SELECT SUM(a.amount) FROM payment_allocations a WHERE a.status = 'LIVE' AND a.target_payment_id = p.id), 0)
                """, String.class));
    }

    /** M4: a register's balance is opening + KP - KW of posted documents, and no day ends below zero. */
    private static void m4(JdbcTemplate jdbc, List<String> out) {
        out.addAll(jdbc.queryForList("""
                SELECT 'M4 register ' || r.code || ': balance ' || r.balance || ' but documents give '
                       || (r.opening_balance + COALESCE((SELECT SUM(CASE WHEN p.direction = 'IN' THEN p.amount ELSE -p.amount END)
                                                         FROM payment_entries p WHERE p.register_id = r.id AND p.status = 'POSTED'), 0))
                FROM cash_registers r
                WHERE r.balance <> r.opening_balance + COALESCE((SELECT SUM(CASE WHEN p.direction = 'IN' THEN p.amount ELSE -p.amount END)
                                                                 FROM payment_entries p WHERE p.register_id = r.id AND p.status = 'POSTED'), 0)
                """, String.class));
        out.addAll(jdbc.queryForList("""
                SELECT 'M4 register ' || code || ': negative balance ' || running || ' at the end of ' || payment_date FROM (
                    SELECT r.code, d.payment_date,
                           r.opening_balance + SUM(d.net) OVER (PARTITION BY r.id ORDER BY d.payment_date) AS running
                    FROM cash_registers r
                    JOIN (SELECT register_id, payment_date, SUM(CASE WHEN direction = 'IN' THEN amount ELSE -amount END) net
                          FROM payment_entries WHERE status = 'POSTED' AND register_id IS NOT NULL
                          GROUP BY register_id, payment_date) d ON d.register_id = r.id) x
                WHERE running < 0
                """, String.class));
    }

    /**
     * M5: each closed report adds up, matches its documents (totals of posted ones; {@code document_count} = posted and
     * cancelled, decision 11), starts on the register's opening date when first and continues the previous one.
     */
    private static void m5(JdbcTemplate jdbc, List<String> out) {
        out.addAll(jdbc.queryForList("""
                SELECT 'M5 report ' || c.number || ': closing ' || c.closing_balance || ' <> opening ' || c.opening_balance
                       || ' + in ' || c.total_in || ' - out ' || c.total_out
                FROM cash_reports c WHERE c.status = 'CLOSED' AND c.closing_balance <> c.opening_balance + c.total_in - c.total_out
                """, String.class));
        out.addAll(jdbc.queryForList("""
                SELECT 'M5 report ' || c.number || ': totals ' || c.total_in || '/' || c.total_out || ' differ from its documents'
                FROM cash_reports c
                WHERE c.status = 'CLOSED' AND (c.total_in, c.total_out) IS DISTINCT FROM (
                    (SELECT COALESCE(SUM(p.amount), 0) FROM payment_entries p WHERE p.register_id = c.register_id
                       AND p.status = 'POSTED' AND p.direction = 'IN' AND p.payment_date BETWEEN c.period_from AND c.period_to),
                    (SELECT COALESCE(SUM(p.amount), 0) FROM payment_entries p WHERE p.register_id = c.register_id
                       AND p.status = 'POSTED' AND p.direction = 'OUT' AND p.payment_date BETWEEN c.period_from AND c.period_to))
                """, String.class));
        out.addAll(jdbc.queryForList("""
                SELECT 'M5 report ' || c.number || ': document_count ' || c.document_count || ' but its period has '
                       || d.n || ' documents'
                FROM cash_reports c
                CROSS JOIN LATERAL (SELECT count(*) AS n FROM payment_entries p WHERE p.register_id = c.register_id
                                      AND p.payment_date BETWEEN c.period_from AND c.period_to) d
                WHERE c.status = 'CLOSED' AND c.document_count <> d.n
                """, String.class));
        out.addAll(jdbc.queryForList("""
                SELECT 'M5 report ' || number || ': ' || problem FROM (
                    SELECT c.number,
                           CASE WHEN prev_to IS NULL AND c.opening_balance <> r.opening_balance THEN 'first report does not open with the register balance'
                                WHEN prev_to IS NULL AND c.period_from <> r.opening_date THEN 'first report does not start on the register opening date'
                                WHEN prev_to IS NOT NULL AND c.opening_balance <> prev_closing THEN 'opening differs from the previous closing'
                                WHEN prev_to IS NOT NULL AND c.period_from <> prev_to + 1 THEN 'period does not follow the previous one' END AS problem
                    FROM (SELECT x.*, LAG(period_to) OVER w AS prev_to, LAG(closing_balance) OVER w AS prev_closing
                          FROM cash_reports x
                          WINDOW w AS (PARTITION BY x.register_id ORDER BY x.period_from)) c
                    JOIN cash_registers r ON r.id = c.register_id
                    WHERE c.status = 'CLOSED') y
                WHERE problem IS NOT NULL
                """, String.class));
    }

    /** M7: an allocation joins documents of one company and one counterparty. */
    private static void m7(JdbcTemplate jdbc, List<String> out) {
        out.addAll(jdbc.queryForList("""
                SELECT 'M7 allocation of ' || p.number || ' to invoice ' || i.number || ': different company or counterparty'
                FROM payment_allocations a
                JOIN payment_entries p ON p.id = a.payment_id
                JOIN invoices i ON i.id = a.invoice_id
                WHERE a.company_id <> p.company_id OR i.issuer_company_id <> p.company_id
                   OR p.counterparty_id IS NULL OR i.buyer_counterparty_id IS DISTINCT FROM p.counterparty_id
                """, String.class));
        out.addAll(jdbc.queryForList("""
                SELECT 'M7 allocation of ' || p.number || ' to payment ' || t.number || ': different company or counterparty'
                FROM payment_allocations a
                JOIN payment_entries p ON p.id = a.payment_id
                JOIN payment_entries t ON t.id = a.target_payment_id
                WHERE a.company_id <> p.company_id OR t.company_id <> p.company_id
                   OR p.counterparty_id IS NULL OR t.counterparty_id IS NULL
                   OR t.counterparty_id IS DISTINCT FROM p.counterparty_id
                """, String.class));
        if (purchaseInvoicesExist(jdbc)) {
            out.addAll(jdbc.queryForList("""
                    SELECT 'M7 allocation of ' || p.number || ' to purchase invoice ' || i.number || ': different company or counterparty'
                    FROM payment_allocations a
                    JOIN payment_entries p ON p.id = a.payment_id
                    JOIN purchase_invoices i ON i.id = a.purchase_invoice_id
                    WHERE a.company_id <> p.company_id OR i.company_id <> p.company_id
                       OR p.counterparty_id IS NULL OR i.counterparty_id IS DISTINCT FROM p.counterparty_id
                    """, String.class));
        }
    }

    /** {@code purchase_invoices} arrives with V8; until then its checks are skipped. */
    private static boolean purchaseInvoicesExist(JdbcTemplate jdbc) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT to_regclass('purchase_invoices') IS NOT NULL", Boolean.class));
    }
}
