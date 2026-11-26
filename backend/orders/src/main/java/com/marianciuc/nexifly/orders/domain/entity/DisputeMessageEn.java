package com.marianciuc.nexifly.orders.domain.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "dispute_messages")
@Getter
@Setter
@NoArgsConstructor
public class DisputeMessageEn {
    @Id
    private UUID id;
    private UUID disputeId;
    private String author;
    /** buyer | seller | moderator */
    private String role;
    private String text;
    @Column(name = "created_at")
    private Instant createdAt;
}
