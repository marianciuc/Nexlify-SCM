package com.marianciuc.nexifly.inventory.location;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** A zone of a warehouse: a named group of locations ({@code STORAGE | RECEIVING | SHIPPING | QUARANTINE}). */
@Entity
@Table(name = "warehouse_zones")
@Getter
@Setter
public class WarehouseZone {

    public static final String STORAGE = "STORAGE";
    public static final java.util.Set<String> KINDS = java.util.Set.of(STORAGE, "RECEIVING", "SHIPPING", "QUARANTINE");

    @Id
    private UUID id;
    @Column(name = "warehouse_id")
    private UUID warehouseId;
    private String code;
    private String name;
    private String kind = STORAGE;
}
