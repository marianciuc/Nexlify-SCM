package com.marianciuc.nexifly.inventory.transfer;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface StockTransferRepository extends JpaRepository<StockTransfer, UUID> {

    List<StockTransfer> findByOwnerCompanyIdOrderByCreatedAtDesc(UUID ownerCompanyId);

    Optional<StockTransfer> findByOwnerCompanyIdAndNumber(UUID ownerCompanyId, String number);

    Optional<StockTransfer> findByIdAndOwnerCompanyId(UUID id, UUID ownerCompanyId);

    @Query(value = "SELECT * FROM stock_transfers WHERE id = :id FOR UPDATE", nativeQuery = true)
    Optional<StockTransfer> lockById(UUID id);

    /** Units in transit into a warehouse per offer (open MM+): [offerId, qty]. */
    @Query("""
            SELECT t.offerId, SUM(t.quantity) FROM StockTransfer t
            WHERE t.toWarehouseId = :warehouseId AND t.status = com.marianciuc.nexifly.inventory.transfer.StockTransfer.Status.IN_TRANSIT
            GROUP BY t.offerId
            """)
    List<Object[]> inTransitInto(UUID warehouseId);
}
