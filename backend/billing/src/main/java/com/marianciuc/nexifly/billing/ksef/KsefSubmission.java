package com.marianciuc.nexifly.billing.ksef;

import java.time.Instant;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.AssignedIdEntity;
import com.marianciuc.nexifly.billing.ksef.KsefStateMachine.SubmissionState;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * One invoice on its way to KSeF (V5). {@code sessionRef} is the session that holds the document — after a 440 the
 * session of the original, whose UPO is the one to fetch; {@code invoiceRef} the reference KSeF gave the document.
 * Neither is secret; no token or key is ever stored here. {@code lastErrorText} is KSeF's sanitized text, truncated.
 */
@Entity
@Table(name = "ksef_submissions")
@Getter
@Setter
@NoArgsConstructor
public class KsefSubmission extends AssignedIdEntity<UUID> {

    @Id
    private UUID id;
    @Column(name = "invoice_id")
    private UUID invoiceId;
    @Column(name = "company_id")
    private UUID companyId;
    @Enumerated(EnumType.STRING)
    private SubmissionState state;
    private int attempts;
    @Column(name = "status_retries")
    private int statusRetries;
    @Column(name = "first_attempt_at")
    private Instant firstAttemptAt;
    @Column(name = "next_attempt_at")
    private Instant nextAttemptAt;
    @Column(name = "session_ref")
    private String sessionRef;
    @Column(name = "invoice_ref")
    private String invoiceRef;
    @Column(name = "last_error_code")
    private String lastErrorCode;
    @Column(name = "last_error_text")
    private String lastErrorText;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "updated_at")
    private Instant updatedAt;
    @Version
    private long version;

    KsefSubmission(UUID invoiceId, UUID companyId, Instant now) {
        this.id = UUID.randomUUID();
        this.invoiceId = invoiceId;
        this.companyId = companyId;
        this.state = SubmissionState.QUEUED;
        this.nextAttemptAt = now;
        this.createdAt = now;
        this.updatedAt = now;
    }

    @Override
    public String toString() {
        return "KsefSubmission[invoiceId=" + invoiceId + ", state=" + state + ", attempts=" + attempts + "]";
    }
}
