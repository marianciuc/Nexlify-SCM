package com.marianciuc.nexifly.logistic.domain;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Processed driver action (offline queue replay dedupe by the client action id). */
@Entity
@Table(name = "driver_actions")
@Getter
@Setter
@NoArgsConstructor
public class DriverActionEn {
    @Id
    @Column(name = "action_id")
    private String actionId;
    @Column(name = "trip_id", nullable = false)
    private UUID tripId;
    @Column(nullable = false)
    private String type;
    private String result;
    @Column(name = "received_at", nullable = false)
    private Instant receivedAt = Instant.now();
}
