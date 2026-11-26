package com.marianciuc.nexifly.inventory.catalog;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** Local copy of seller company data shown on offers (owner: users service). */
@Entity
@Table(name = "seller_profiles")
@Getter
@Setter
public class SellerProfile {

    @Id
    @Column(name = "company_id")
    private UUID companyId;
    private String name;
    private String city;
    private String nip;
    private int score;
    @Column(name = "orders_count")
    private int ordersCount;
    private boolean verified;
    private boolean blocked;
    private String capabilities = "SELL";
    @Column(name = "updated_at")
    private java.time.Instant updatedAt;
}
