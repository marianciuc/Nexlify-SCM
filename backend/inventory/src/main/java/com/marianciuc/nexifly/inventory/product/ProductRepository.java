package com.marianciuc.nexifly.inventory.product;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProductRepository extends JpaRepository<Product, UUID> {

    Optional<Product> findByIdAndCompanyId(UUID id, UUID companyId);

    Optional<Product> findByCompanyIdAndSku(UUID companyId, String sku);

    boolean existsByCompanyIdAndSku(UUID companyId, String sku);

    boolean existsByCompanyIdAndSkuAndIdNot(UUID companyId, String sku, UUID id);

    boolean existsByCompanyIdAndGtinAndStatus(UUID companyId, String gtin, String status);

    boolean existsByCompanyIdAndGtinAndStatusAndIdNot(UUID companyId, String gtin, String status, UUID id);

    /** {@code pattern}: lower-case, LIKE-escaped with {@code !}, wrapped in %…%; {@code status} empty = any. */
    @Query("""
            SELECT p FROM Product p
            WHERE p.companyId = :companyId
              AND (:status = '' OR p.status = :status)
              AND (lower(p.name) LIKE :pattern ESCAPE '!' OR lower(p.sku) LIKE :pattern ESCAPE '!'
                   OR lower(COALESCE(p.gtin, '')) LIKE :pattern ESCAPE '!')
            """)
    Page<Product> search(@Param("companyId") UUID companyId, @Param("pattern") String pattern,
                         @Param("status") String status, Pageable pageable);
}
