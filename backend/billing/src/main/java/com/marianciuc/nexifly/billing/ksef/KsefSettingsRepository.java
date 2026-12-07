package com.marianciuc.nexifly.billing.ksef;

import java.time.Instant;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface KsefSettingsRepository extends JpaRepository<KsefSettings, UUID> {

    /**
     * Stores the result of a connection check without touching {@code version} or any setting: a settings change
     * running at the same time is neither refused nor overwritten (the entity never writes these columns). Written
     * only while {@code fingerprint} is still the stored certificate's: a check that ran with credentials a PUT
     * replaced meanwhile writes nothing (0 rows).
     */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update KsefSettings s set s.lastCheckAt = :at, s.lastCheckOk = :ok, s.lastCheckMessage = :message"
            + " where s.companyId = :companyId and ((:fingerprint is null and s.certificateFingerprint is null)"
            + " or s.certificateFingerprint = :fingerprint)")
    int recordCheck(@Param("companyId") UUID companyId, @Param("fingerprint") String fingerprint,
                    @Param("at") Instant at, @Param("ok") boolean ok, @Param("message") String message);
}
