package com.marianciuc.nexifly.users.domain;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.users.support.CsvSetConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** Company KYB history row ({@code platform/companies-types.ts:CompanyKybEvent}). */
@Entity
@Table(name = "kyb_events")
@Getter
@Setter
public class KybEvent {

    @Id
    private UUID id;
    @Column(nullable = false)
    private UUID companyId;
    /** SUBMITTED | VERIFIED | REVERIFICATION_REQUIRED | BLOCKED | UNBLOCKED | REJECTED */
    @Column(nullable = false)
    private String kind;
    @Column(nullable = false)
    private Instant at;
    private String actor;
    @Convert(converter = CsvSetConverter.class)
    private Set<String> capabilities;
    private Instant dueAt;
    private Boolean open;
    private String note;
}
