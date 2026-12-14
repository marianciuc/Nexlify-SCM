package com.marianciuc.nexifly.inventory.stock;

import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.inventory.common.JsonText;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import tools.jackson.core.type.TypeReference;

/** Reorder point + notification targets of one offer in one warehouse ({@code StockLevel.id}). */
@Entity
@Table(name = "stock_levels")
@Getter
@Setter
public class StockLevelSetting {

    private static final TypeReference<List<String>> LIST = new TypeReference<>() {
    };

    @Id
    private UUID id;
    @Column(name = "offer_id")
    private UUID offerId;
    @Column(name = "warehouse_id")
    private UUID warehouseId;
    @Column(name = "reorder_point")
    private int reorderPoint;
    @Column(name = "max_level")
    private Integer maxLevel;
    @Column(name = "reorder_qty")
    private Integer reorderQty;
    @Column(name = "notify")
    private String notifyJson = "[\"WSV\"]";
    @Column(name = "low_notified")
    private boolean lowNotified;

    public List<String> notifyRoles() {
        return JsonText.read(notifyJson, LIST, List.of());
    }

    public void notifyRoles(List<String> roles) {
        this.notifyJson = JsonText.write(roles == null ? List.of() : roles);
    }
}
