package com.marianciuc.nexifly.billing.company;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import com.marianciuc.nexifly.billing.common.AssignedIdEntity;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Billing's snapshot of a company's invoice requisites and KYB tier (source: users). */
@Entity
@Table(name = "company_profiles")
@Getter
@Setter
@NoArgsConstructor
public class CompanyProfile extends AssignedIdEntity<UUID> {

    @Id
    @Column(name = "company_id")
    private UUID companyId;
    private String name;
    private String nip;
    private String address;
    /** Structured seller address for FA(3); null while only the joined {@link #address} is known. */
    private String street;
    @Column(name = "postal_code")
    private String postalCode;
    private String city;
    private String country;
    private String iban;
    private String email;
    @Column(name = "kyb_risk")
    private String kybRisk;
    @Column(name = "kyb_verified")
    private boolean kybVerified;
    @Column(name = "verified_at")
    private Instant verifiedAt;
    @Column(name = "synced_at")
    private Instant syncedAt;

    public CompanyProfile(UUID companyId, String name, String nip, String address, String iban) {
        this.companyId = companyId;
        this.name = name;
        this.nip = nip;
        this.address = address == null ? "" : address;
        this.iban = iban == null ? "" : iban;
        this.kybRisk = "MEDIUM";
        this.syncedAt = Instant.now();
    }

    @Override
    public UUID getId() {
        return companyId;
    }

    /** Has the fields art. 106e requires on an invoice. */
    public boolean isComplete() {
        return name != null && !name.isBlank() && nip != null && !nip.isBlank();
    }
}
