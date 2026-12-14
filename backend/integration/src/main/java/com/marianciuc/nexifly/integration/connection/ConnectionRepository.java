package com.marianciuc.nexifly.integration.connection;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface ConnectionRepository extends JpaRepository<ConnectionEn, UUID> {

    List<ConnectionEn> findByCompanyIdOrderByCreatedAtDesc(UUID companyId);

    Optional<ConnectionEn> findByKeyHash(String keyHash);

    @Modifying
    @Query("update ConnectionEn c set c.status = 'REVOKED', c.revokedAt = ?2 where c.companyId = ?1 and c.status = 'ACTIVE'")
    int revokeAllOfCompany(UUID companyId, java.time.Instant at);
}
