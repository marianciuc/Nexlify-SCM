package com.marianciuc.nexifly.billing.ksef;

import java.time.Instant;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.AssignedIdEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * A company's KSeF settings (V4). {@code certificateEnc} and {@code privateKeyEnc} are AES-256-GCM ciphertext, never
 * plaintext; {@link #toString()} prints neither. No row means KSeF is off.
 */
@Entity
@Table(name = "ksef_settings")
@Getter
@Setter
@NoArgsConstructor
public class KsefSettings extends AssignedIdEntity<UUID> {

    public static final String ENVIRONMENT_TEST = "TEST";

    @Id
    @Column(name = "company_id")
    private UUID companyId;
    private boolean enabled;
    private String environment = ENVIRONMENT_TEST;
    @Column(name = "context_nip")
    private String contextNip;
    @Column(name = "send_without_nip")
    private boolean sendWithoutNip;
    @Column(name = "certificate_enc")
    private String certificateEnc;
    @Column(name = "private_key_enc")
    private String privateKeyEnc;
    @Column(name = "certificate_fingerprint")
    private String certificateFingerprint;
    @Column(name = "certificate_valid_to")
    private Instant certificateValidTo;
    // written only by KsefSettingsRepository.recordCheck: a settings save never overwrites a newer check result
    @Column(name = "last_check_at", insertable = false, updatable = false)
    private Instant lastCheckAt;
    @Column(name = "last_check_ok", insertable = false, updatable = false)
    private Boolean lastCheckOk;
    @Column(name = "last_check_message", insertable = false, updatable = false)
    private String lastCheckMessage;
    @Column(name = "updated_at")
    private Instant updatedAt;
    @Column(name = "updated_by")
    private String updatedBy;
    @Version
    private long version;

    public KsefSettings(UUID companyId) {
        this.companyId = companyId;
    }

    @Override
    public UUID getId() {
        return companyId;
    }

    boolean hasCertificate() {
        return certificateEnc != null && privateKeyEnc != null;
    }

    void clearCertificate() {
        certificateEnc = null;
        privateKeyEnc = null;
        certificateFingerprint = null;
        certificateValidTo = null;
    }

    @Override
    public String toString() {
        return "KsefSettings[companyId=" + companyId + ", enabled=" + enabled + ", environment=" + environment
                + ", certificate=" + (hasCertificate() ? "<encrypted>" : "<none>") + ", version=" + version + "]";
    }
}
