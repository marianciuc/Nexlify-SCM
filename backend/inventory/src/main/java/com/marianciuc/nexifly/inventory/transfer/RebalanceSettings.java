package com.marianciuc.nexifly.inventory.transfer;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** Per-seller rebalancing thresholds (DRW-301). Defaults 7 / 21 / 14 days, auto-propose on (vault 39 §4.1). */
@Entity
@Table(name = "rebalance_settings")
@Getter
@Setter
public class RebalanceSettings {

    public static final int DEFAULT_MIN = 7;
    public static final int DEFAULT_MAX = 21;
    public static final int DEFAULT_TARGET = 14;

    @Id
    @Column(name = "owner_company_id")
    private UUID ownerCompanyId;
    @Column(name = "min_cover_days")
    private int minCoverDays = DEFAULT_MIN;
    @Column(name = "max_cover_days")
    private int maxCoverDays = DEFAULT_MAX;
    @Column(name = "target_cover_days")
    private int targetCoverDays = DEFAULT_TARGET;
    @Column(name = "auto_propose")
    private boolean autoPropose = true;
    @Column(name = "updated_at")
    private Instant updatedAt;

    public static RebalanceSettings defaults(UUID ownerCompanyId) {
        RebalanceSettings s = new RebalanceSettings();
        s.setOwnerCompanyId(ownerCompanyId);
        return s;
    }
}
