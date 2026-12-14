package com.marianciuc.nexifly.billing.commission;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import com.marianciuc.nexifly.billing.common.AssignedIdEntity;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Rate schedule entry: from {@code validFrom} the category's rate is {@code toRate} (a future date = SCHEDULED). */
@Entity
@Table(name = "commission_rate_changes")
@Getter
@Setter
@NoArgsConstructor
public class CommissionRateChange extends AssignedIdEntity<UUID> {

    @Id
    private UUID id;
    @Column(name = "category_id")
    private String categoryId;
    @Column(name = "from_rate")
    private BigDecimal fromRate;
    @Column(name = "to_rate")
    private BigDecimal toRate;
    @Column(name = "valid_from")
    private LocalDate validFrom;
    @Column(name = "changed_by")
    private String changedBy;
    @Column(name = "created_at")
    private Instant createdAt;
}
