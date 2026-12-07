package com.marianciuc.nexifly.billing.direct;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.AssignedIdEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * A company's invoice settings (V3): the payment method an invoice gets when the issue request names none, and the
 * VAT-exemption basis ({@code kind} + {@code text}, both or neither) printed on invoices with a ZW line. No row means
 * the defaults.
 */
@Entity
@Table(name = "invoice_settings")
@Getter
@Setter
@NoArgsConstructor
public class InvoiceSettings extends AssignedIdEntity<UUID> {

    /** The payment methods an invoice may carry; the one list the issue request and the settings validate against. */
    static final Set<String> PAYMENT_METHODS = Set.of("PRZELEW", "GOTOWKA", "KARTA");
    static final String DEFAULT_PAYMENT_METHOD = "PRZELEW";
    static final Set<String> EXEMPTION_KINDS = Set.of("USTAWA", "DYREKTYWA", "INNA");
    static final int EXEMPTION_TEXT_MAX = 256;

    /** Upper-cased and trimmed, or null for a missing or blank method; membership in {@link #PAYMENT_METHODS} is the caller's check. */
    static String normalizeMethod(String raw) {
        return raw == null || raw.isBlank() ? null : raw.trim().toUpperCase(java.util.Locale.ROOT);
    }

    @Id
    @Column(name = "company_id")
    private UUID companyId;
    @Column(name = "default_payment_method")
    private String defaultPaymentMethod = DEFAULT_PAYMENT_METHOD;
    @Column(name = "exemption_basis_kind")
    private String exemptionBasisKind;
    @Column(name = "exemption_basis_text")
    private String exemptionBasisText;
    @Column(name = "updated_at")
    private Instant updatedAt;
    @Column(name = "updated_by")
    private String updatedBy;
    @Version
    private long version;

    public InvoiceSettings(UUID companyId) {
        this.companyId = companyId;
    }

    @Override
    public UUID getId() {
        return companyId;
    }
}
