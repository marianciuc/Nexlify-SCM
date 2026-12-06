package com.marianciuc.nexifly.inventory.partner;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CounterpartyRepository extends JpaRepository<Counterparty, UUID> {

    Optional<Counterparty> findByIdAndCompanyId(UUID id, UUID companyId);

    Optional<Counterparty> findFirstByCompanyIdAndNip(UUID companyId, String nip);

    boolean existsByCompanyIdAndNipAndIdNot(UUID companyId, String nip, UUID id);

    /**
     * {@code pattern}: lower-case, LIKE-escaped with {@code !}, wrapped in %...%; {@code status} empty = any;
     * {@code kind} is '' (any), 'CUSTOMER' or 'SUPPLIER'.
     */
    @Query("""
            SELECT c FROM Counterparty c
            WHERE c.companyId = :companyId
              AND (:status = '' OR c.status = :status)
              AND (:kind = '' OR (:kind = 'CUSTOMER' AND c.customer = true) OR (:kind = 'SUPPLIER' AND c.supplier = true))
              AND (lower(c.name) LIKE :pattern ESCAPE '!' OR lower(COALESCE(c.shortName, '')) LIKE :pattern ESCAPE '!'
                   OR COALESCE(c.nip, '') LIKE :pattern ESCAPE '!')
            """)
    Page<Counterparty> search(@Param("companyId") UUID companyId, @Param("pattern") String pattern,
                              @Param("status") String status, @Param("kind") String kind, Pageable pageable);
}
