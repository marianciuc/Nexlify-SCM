package com.marianciuc.nexifly.inventory.catalog;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** kind: CREATED | CATEGORY | MERGED | EDITED | DISCONTINUED. */
@Entity
@Table(name = "master_product_history")
@Getter
@Setter
@NoArgsConstructor
public class MasterProductHistory {

    @Id
    private UUID id;
    @Column(name = "product_id")
    private UUID productId;
    private String kind;
    private String subject;
    private Instant at;
    private String actor;

    public MasterProductHistory(UUID productId, String kind, String subject, Instant at, String actor) {
        this.id = UUID.randomUUID();
        this.productId = productId;
        this.kind = kind;
        this.subject = subject;
        this.at = at;
        this.actor = actor;
    }
}
