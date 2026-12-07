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
     * running at the same time is neither refused nor overwritten (the entity never writes these columns).
     */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update KsefSettings s set s.lastCheckAt = :at, s.lastCheckOk = :ok, s.lastCheckMessage = :message"
            + " where s.companyId = :companyId")
    int recordCheck(@Param("companyId") UUID companyId, @Param("at") Instant at, @Param("ok") boolean ok,
                    @Param("message") String message);
}
