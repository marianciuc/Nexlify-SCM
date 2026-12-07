package com.marianciuc.nexifly.inventory.trade.price;

import java.util.Optional;
import jakarta.persistence.LockModeType;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TradePriceListRepository extends JpaRepository<TradePriceList, UUID> {

    Optional<TradePriceList> findByIdAndCompanyId(UUID id, UUID companyId);

    /** The row taken {@code FOR UPDATE}: two saves of one list queue up instead of colliding on its tiers. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT l FROM TradePriceList l WHERE l.id = :id AND l.companyId = :companyId")
    Optional<TradePriceList> findForUpdate(@Param("id") UUID id, @Param("companyId") UUID companyId);

    boolean existsByCompanyIdAndNameAndIdNot(UUID companyId, String name, UUID id);

    /** {@code status}: '' (any), 'ACTIVE' or 'ARCHIVED'; {@code pattern}: lower-case, LIKE-escaped with {@code !}. */
    @Query("""
            SELECT l FROM TradePriceList l
            WHERE l.companyId = :companyId
              AND (:status = '' OR (:status = 'ACTIVE' AND l.active = true) OR (:status = 'ARCHIVED' AND l.active = false))
              AND lower(l.name) LIKE :pattern ESCAPE '!'
            """)
    Page<TradePriceList> search(@Param("companyId") UUID companyId, @Param("pattern") String pattern,
                                @Param("status") String status, Pageable pageable);
}
