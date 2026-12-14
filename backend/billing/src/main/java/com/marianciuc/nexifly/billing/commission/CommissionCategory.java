package com.marianciuc.nexifly.billing.commission;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "commission_categories")
@Getter
@Setter
@NoArgsConstructor
public class CommissionCategory {

    @Id
    @Column(name = "category_id")
    private String categoryId;
    private String name;
    @Column(name = "seller_count")
    private int sellerCount;
}
