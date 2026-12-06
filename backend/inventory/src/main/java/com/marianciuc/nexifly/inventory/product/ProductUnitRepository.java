package com.marianciuc.nexifly.inventory.product;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProductUnitRepository extends JpaRepository<ProductUnit, ProductUnit.Key> {

    List<ProductUnit> findByProductIdOrderByUnitCode(UUID productId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM ProductUnit u WHERE u.productId = :productId")
    void deleteByProductId(@Param("productId") UUID productId);

    /** The units dictionary (code, label), ordered by code. */
    @Query(value = "SELECT code AS code, label AS label FROM units ORDER BY code", nativeQuery = true)
    List<UnitRow> dictionary();

    /** Is the GTIN the GTIN of another ACTIVE product of the company, or of a unit of another product of it? */
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM products p WHERE p.company_id = :company AND p.id <> :productId
                             AND p.status = 'ACTIVE' AND p.gtin = :gtin)
                OR EXISTS (SELECT 1 FROM product_units u JOIN products p ON p.id = u.product_id
                           WHERE p.company_id = :company AND u.product_id <> :productId AND u.gtin = :gtin)""",
            nativeQuery = true)
    boolean gtinUsedElsewhere(@Param("company") UUID company, @Param("productId") UUID productId,
                              @Param("gtin") String gtin);

    interface UnitRow {
        String getCode();

        String getLabel();
    }
}
