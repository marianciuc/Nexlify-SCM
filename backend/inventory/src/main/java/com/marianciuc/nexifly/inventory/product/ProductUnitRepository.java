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

    interface UnitRow {
        String getCode();

        String getLabel();
    }
}
