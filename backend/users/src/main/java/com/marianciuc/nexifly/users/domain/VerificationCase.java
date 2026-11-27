package com.marianciuc.nexifly.users.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.users.support.CsvSetConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;

/** KYB case (vault 37 §3). Registry results and risk factors are kept as JSON documents (read model for the UI). */
@Entity
@Table(name = "verification_cases")
@Getter
@Setter
public class VerificationCase {

    public enum Status { PENDING, NEEDS_INFO, VERIFIED, REJECTED, REVERIFICATION_DUE, BLOCKED }

    @Id
    private UUID id;

    @Column(nullable = false)
    private UUID companyId;

    /** INITIAL | REVERIFICATION */
    @Column(nullable = false)
    private String type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Convert(converter = CsvSetConverter.class)
    @Column(nullable = false)
    private Set<String> requestedCapabilities = new LinkedHashSet<>();

    @Column(nullable = false)
    private Instant submittedAt;
    @Column(nullable = false)
    private Instant slaDueAt;
    private String applicantEmail;

    private int kybPoints;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RiskTier kybTier = RiskTier.LOW;

    @Column(nullable = false)
    private String registriesJson = "[]";
    @Column(nullable = false)
    private String riskFactorsJson = "[]";
    /** Pipe-separated KRS representatives. */
    @Column(nullable = false)
    private String representatives = "";

    private String blockingFlagCode;
    private String blockingFlagDetail;

    @Convert(converter = CsvSetConverter.class)
    private Set<String> decisionCapabilities;
    @Enumerated(EnumType.STRING)
    private RiskTier decisionTier;
    private LocalDate decisionReverifyAt;
    private String decisionNote;
    private Instant decidedAt;
    private UUID decidedBy;

    private String rejectionReason;
    private String rejectionMessage;

    @Convert(converter = CsvSetConverter.class)
    private Set<String> infoDocuments;
    private String infoMessage;
    private Instant infoDueAt;

    /** RUNNING | COMPLETED | PARTIAL; null on cases scored before BL-54 (treated as COMPLETED). */
    private String checksStatus;
    /** The pending request re-runs the integration check of this case (officer recheck / resubmission). */
    private boolean checksRerun;
    private Instant checksRequestedAt;
    private Instant checksDispatchedAt;
    private Instant checksCompletedAt;
    private UUID registryCheckId;
    /** MOCK | LIVE, as reported by integration. */
    private String registryMode;
    /** Merged canonical registry record the case was scored on (users {@code RegistryRecord} as JSON). */
    private String registryRecordJson;

    @Version
    private long version;

    public boolean checksRunning() {
        return "RUNNING".equals(checksStatus);
    }

    public boolean isOpen() {
        return status == Status.PENDING || status == Status.NEEDS_INFO || status == Status.REVERIFICATION_DUE;
    }
}
