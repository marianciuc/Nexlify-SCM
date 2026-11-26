package com.marianciuc.nexifly.inventory.stock;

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

@Entity
@Table(name = "warehouses")
@Getter
@Setter
public class Warehouse {

    @Id
    private UUID id;
    @Column(name = "owner_company_id")
    private UUID ownerCompanyId;
    private String code;
    private String name;
    private String address = "";
    private BigDecimal lat;
    private BigDecimal lng;
    private int docks = 1;
    private String hours = "";
    private String zones = "";
    @Column(name = "capacity_units")
    private int capacityUnits = 10000;
    private boolean active = true;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "updated_at")
    private Instant updatedAt;
    @Version
    private long version;
}
