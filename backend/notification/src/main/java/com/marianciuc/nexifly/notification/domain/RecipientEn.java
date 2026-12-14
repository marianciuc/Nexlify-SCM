package com.marianciuc.nexifly.notification.domain;

import java.time.Instant;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Projection of a person who can receive notifications: (company, roles, email). */
@Entity
@Table(name = "recipients")
@Getter
@Setter
@NoArgsConstructor
public class RecipientEn {

    @Id
    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "company_id")
    private UUID companyId;

    private String email;

    /** Comma-separated role codes without the ROLE_ prefix. */
    @Column(nullable = false, length = 512)
    private String roles = "";

    @Column(nullable = false, length = 5)
    private String locale = "pl";

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "last_seen_at")
    private Instant lastSeenAt;

    public Set<String> roleSet() {
        return Arrays.stream(roles.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toSet());
    }
}
