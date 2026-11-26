package com.marianciuc.nexifly.inventory.pricing;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** Local read model of buyer companies (owner: users) used to resolve contract buyers. */
@Entity
@Table(name = "pricing_buyers")
@Getter
@Setter
public class PricingBuyer {

    @Id
    @Column(name = "company_id")
    private UUID companyId;
    private String name;
}
