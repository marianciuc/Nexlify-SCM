package com.marianciuc.nexifly.inventory.mixup;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface MixupHintRepository extends JpaRepository<MixupHint, UUID> {

    List<MixupHint> findByStocktakeIdOrderByScoreDescCreatedAtAsc(UUID stocktakeId);

    List<MixupHint> findByStocktakeIdAndStatusOrderByDecidedAtAscIdAsc(UUID stocktakeId, String status);

    @Query(value = "SELECT * FROM mixup_hints WHERE id = :id FOR UPDATE", nativeQuery = true)
    Optional<MixupHint> lockById(UUID id);

    @Query("""
            SELECT h FROM MixupHint h WHERE h.companyId = :company
              AND (:status IS NULL OR h.status = :status) AND (:warehouse IS NULL OR h.warehouseId = :warehouse)
              AND (:includeClosed = true OR h.status <> 'NEW' OR h.stocktakeId IS NULL
                   OR h.stocktakeId NOT IN (SELECT s.id FROM Stocktake s WHERE s.status = 'POSTED'))
            ORDER BY h.createdAt DESC, h.id""")
    List<MixupHint> search(UUID company, String status, UUID warehouse, boolean includeClosed,
                           org.springframework.data.domain.Pageable page);

    @Query("SELECT h FROM MixupHint h WHERE h.id IN :ids")
    List<MixupHint> byIds(Collection<UUID> ids);
}
