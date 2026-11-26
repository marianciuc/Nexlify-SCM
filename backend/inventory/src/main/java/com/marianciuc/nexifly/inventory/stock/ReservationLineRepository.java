package com.marianciuc.nexifly.inventory.stock;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ReservationLineRepository extends JpaRepository<ReservationLine, UUID> {

    List<Reservation.Status> HOLDING = List.of(Reservation.Status.ACTIVE, Reservation.Status.CONFIRMED);

    List<ReservationLine> findByReservationId(UUID reservationId);

    List<ReservationLine> findByReservationIdIn(Collection<UUID> reservationIds);

    /** Open lines of holding reservations per offer: [offerId, orders, quantity]. */
    @Query("""
            SELECT l.offerId, COUNT(DISTINCT l.reservationId), SUM(l.qty - l.consumedQty)
            FROM ReservationLine l, Reservation r
            WHERE r.id = l.reservationId AND r.status IN :holding AND l.offerId IN :offerIds
            GROUP BY l.offerId
            """)
    List<Object[]> openByOffer(Collection<UUID> offerIds, Collection<Reservation.Status> holding);

    /** Open lines of holding reservations on given batches (stocktake "move reservation"). */
    @Query("""
            SELECT l FROM ReservationLine l, Reservation r
            WHERE r.id = l.reservationId AND r.status IN :holding AND l.batchId = :batchId
              AND l.qty > l.consumedQty
            """)
    List<ReservationLine> openOnBatch(UUID batchId, Collection<Reservation.Status> holding);
}
