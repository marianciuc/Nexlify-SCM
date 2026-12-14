package com.marianciuc.nexifly.inventory.stock;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ReservationRepository extends JpaRepository<Reservation, UUID> {

    List<Reservation> findByOrderId(UUID orderId);

    Optional<Reservation> findByOrderIdAndSellerCompanyId(UUID orderId, UUID sellerCompanyId);

    @Query(value = "SELECT * FROM reservations WHERE id = :id FOR UPDATE", nativeQuery = true)
    Optional<Reservation> lockById(UUID id);

    /** Expiry job batch: other instances skip rows already being processed. */
    @Query(value = "SELECT * FROM reservations WHERE status = 'ACTIVE' AND expires_at < :now "
            + "ORDER BY expires_at LIMIT :limit FOR UPDATE SKIP LOCKED", nativeQuery = true)
    List<Reservation> lockExpired(Instant now, int limit);
}
