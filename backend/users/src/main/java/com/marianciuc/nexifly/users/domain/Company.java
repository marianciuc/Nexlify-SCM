package com.marianciuc.nexifly.users.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.users.support.CsvSetConverter;
import jakarta.persistence.Column;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;

/**
 * Tenant. {@code status} is the KYB status (vault 37 §6); blocking is orthogonal ({@code blocked}) so that unblocking
 * restores the previous KYB status and the admin screen can show {@code kybStatus} next to the block.
 */
@Entity
@Table(name = "companies")
@Getter
@Setter
public class Company {

    @Id
    private UUID id;

    @Column(name = "legal_name", nullable = false)
    private String name;

    @Column(name = "trade_name")
    private String shortName;

    @Column(name = "tax_id", nullable = false, unique = true)
    private String nip;

    private String regon;
    private String krs;
    private String legalForm;
    private String street;
    private String postalCode;
    private String city;

    /** Contact e-mail of the company (registration). */
    private String email;
    private String phone;
    private String invoiceEmail;

    @Column(name = "payments_terms_days", nullable = false)
    private int paymentTermDays;

    private boolean ksef;

    @Convert(converter = CsvSetConverter.class)
    @Column(nullable = false)
    private Set<String> capabilities = new LinkedHashSet<>();

    @Convert(converter = CsvSetConverter.class)
    @Column(nullable = false)
    private Set<String> requestedCapabilities = new LinkedHashSet<>();

    @Enumerated(EnumType.STRING)
    @Column(name = "verification_status", nullable = false)
    private KybStatus status = KybStatus.NOT_VERIFIED;

    @Enumerated(EnumType.STRING)
    private RiskTier kybTier;
    private Instant verifiedAt;
    private LocalDate reverifyAt;
    private Instant reverificationDueAt;
    private String rejectionReason;
    private boolean euTrade;

    private String bankIban;
    private String bankName;
    private String bankWhitelist;

    private boolean blocked;
    private String blockReason;
    private String blockNote;
    private Instant blockedAt;
    private String blockedBy;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(length = 1)
    private String buyerTier;
    private Integer buyerScore;
    private Integer sellerScore;

    @Column(name = "is_deleted", nullable = false)
    private boolean deleted;

    @Column(nullable = false)
    private Instant createdAt;
    private Instant updatedAt;

    @Version
    private long version;

    /** Account-level status shown by the shell ({@code account/types.ts:CompanyVerificationStatus}). */
    public String accountStatus() {
        return blocked ? "BLOCKED" : status.name();
    }

    public String displayAddress() {
        StringBuilder sb = new StringBuilder();
        if (street != null && !street.isBlank()) {
            sb.append(street);
        }
        if (city != null && !city.isBlank()) {
            if (!sb.isEmpty()) {
                sb.append(", ");
            }
            if (postalCode != null && !postalCode.isBlank()) {
                sb.append(postalCode).append(' ');
            }
            sb.append(city);
        }
        return sb.toString();
    }

    public String displayShortName() {
        return shortName != null && !shortName.isBlank() ? shortName : name;
    }
}
