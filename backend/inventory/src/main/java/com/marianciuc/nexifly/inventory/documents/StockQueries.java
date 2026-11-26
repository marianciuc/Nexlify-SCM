package com.marianciuc.nexifly.inventory.documents;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import com.marianciuc.nexifly.inventory.stock.Batch;
import com.marianciuc.nexifly.inventory.stock.Reservation;

/**
 * Scalar (id-only) lookups over batches and reservations. They never load entities into the persistence context,
 * so the subsequent {@code BatchRepository.lockByIds} always returns fresh, locked rows.
 */
public interface StockQueries extends Repository<Batch, java.util.UUID> {

    /** [batchId, offerId, batchNo] of the seller's batches with these numbers in one warehouse. */
    @Query("SELECT b.id, b.offerId, b.batchNo FROM Batch b WHERE b.sellerCompanyId = :seller AND b.warehouseId = :warehouseId AND b.batchNo IN :batchNos")
    List<Object[]> batchKeys(UUID seller, UUID warehouseId, Collection<String> batchNos);

    /** [batchId, offerId, sellerCompanyId]. */
    @Query("SELECT b.id, b.offerId, b.sellerCompanyId FROM Batch b WHERE b.id IN :ids")
    List<Object[]> batchOwners(Collection<UUID> ids);

    /** [batchId, orderId] of holding reservation lines with an open quantity on the batches. */
    @Query("""
            SELECT l.batchId, r.orderId FROM ReservationLine l, Reservation r
            WHERE r.id = l.reservationId AND r.status IN :holding AND l.batchId IN :batchIds AND l.qty > l.consumedQty
            ORDER BY r.createdAt
            """)
    List<Object[]> reservedOrders(Collection<UUID> batchIds, Collection<Reservation.Status> holding);
}
