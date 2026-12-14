package com.marianciuc.nexifly.inventory.location;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** A storage place (shelf, bin, pallet position) of a warehouse; every batch lies in exactly one. */
@Entity
@Table(name = "warehouse_locations")
@Getter
@Setter
public class WarehouseLocation {

    @Id
    private UUID id;
    @Column(name = "warehouse_id")
    private UUID warehouseId;
    @Column(name = "zone_id")
    private UUID zoneId;
    private String code;
    private boolean active = true;
    @Column(name = "is_default")
    private boolean isDefault;
}
