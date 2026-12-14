package com.marianciuc.nexifly.billing.it;

import java.time.Instant;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;

/** Plain-SQL invoice rows for the schema and exclusion integration tests (columns the V1 schema requires). */
final class DirectInvoiceRows {

    private DirectInvoiceRows() {
    }

    /** Marketplace-shaped row (buyer company, NIP and address set). */
    static UUID marketplace(JdbcTemplate jdbc, String kind, UUID issuer, UUID buyer, String number, String gross,
                            Instant issuedAt, Instant dueAt, UUID transferId) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO invoices (id, number, kind, status, issuer_company_id, buyer_company_id, issuer_name, issuer_nip,
                    issuer_address, issuer_iban, buyer_name, buyer_nip, buyer_address, seller_name, issued_at, sale_date,
                    due_at, net_amount, vat_amount, gross_amount, transfer_id)
                VALUES (?, ?, ?, 'ISSUED', ?, ?, 'Seller', '7122903451', 'ul. A 1', '', 'Buyer', '5833012343', 'ul. B 2',
                    'Seller', ?, current_date, ?, ?, 0, ?, ?)
                """, id, number, kind, issuer, buyer, java.sql.Timestamp.from(issuedAt),
                dueAt == null ? null : java.sql.Timestamp.from(dueAt), new java.math.BigDecimal(gross),
                new java.math.BigDecimal(gross), transferId);
        return id;
    }

    /** Direct-sale row: no buyer company, no buyer NIP, no buyer address. */
    static UUID direct(JdbcTemplate jdbc, String kind, UUID issuer, String number, String gross, Instant issuedAt,
                       Instant dueAt) {
        return direct(jdbc, kind, issuer, null, number, gross, issuedAt, dueAt);
    }

    /** Direct-sale row addressed to a company that also has an account (buyer company set). */
    static UUID direct(JdbcTemplate jdbc, String kind, UUID issuer, UUID buyerCompany, String number, String gross,
                       Instant issuedAt, Instant dueAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO invoices (id, number, kind, status, issuer_company_id, buyer_company_id, issuer_name, issuer_nip,
                    issuer_address, issuer_iban, buyer_name, seller_name, issued_at, sale_date, due_at, net_amount, vat_amount, gross_amount,
                    source_type)
                VALUES (?, ?, ?, 'ISSUED', ?, ?, 'Seller', '7122903451', 'ul. A 1', '', 'Consumer', 'Seller', ?, current_date,
                    ?, ?, 0, ?, 'SALES_ORDER')
                """, id, number, kind, issuer, buyerCompany, java.sql.Timestamp.from(issuedAt),
                dueAt == null ? null : java.sql.Timestamp.from(dueAt), new java.math.BigDecimal(gross),
                new java.math.BigDecimal(gross));
        return id;
    }
}
