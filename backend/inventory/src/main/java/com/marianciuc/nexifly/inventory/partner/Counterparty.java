package com.marianciuc.nexifly.inventory.partner;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;

/** A customer and/or supplier of a company. */
@Entity
@Table(name = "counterparties")
@Getter
@Setter
public class Counterparty {

    public static final String ACTIVE = "ACTIVE";
    public static final String ARCHIVED = "ARCHIVED";

    @Id
    private UUID id;
    @Column(name = "company_id")
    private UUID companyId;
    private String name;
    @Column(name = "short_name")
    private String shortName;
    private String nip;
    private String regon;
    private String krs;
    private String street;
    @Column(name = "postal_code")
    private String postalCode;
    private String city;
    private String country = "PL";
    private String email;
    private String phone;
    @Column(name = "is_customer")
    private boolean customer;
    @Column(name = "is_supplier")
    private boolean supplier;
    @Column(name = "payment_term_days")
    private int paymentTermDays = 14;
    @Column(name = "discount_pct")
    private BigDecimal discountPct = BigDecimal.ZERO;
    @Column(name = "price_list_id")
    private UUID priceListId;
    private String note;
    private String status = ACTIVE;
    @Column(name = "vat_status")
    private String vatStatus;
    @Column(name = "registry_checked_at")
    private Instant registryCheckedAt;
    @Column(name = "platform_company_id")
    private UUID platformCompanyId;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "created_by")
    private String createdBy;
    @Column(name = "updated_at")
    private Instant updatedAt;
    @Column(name = "updated_by")
    private String updatedBy;
    @Version
    private long version;
}
