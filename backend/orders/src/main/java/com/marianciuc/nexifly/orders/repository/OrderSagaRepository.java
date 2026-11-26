package com.marianciuc.nexifly.orders.repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.marianciuc.nexifly.orders.domain.entity.OrderSagaEn;

public interface OrderSagaRepository extends JpaRepository<OrderSagaEn, UUID> {

    /** Note 08 §5.1 SagaTimeoutJob: due sagas, skipping rows another replica holds. */
    @Query(value = """
            SELECT order_id FROM orders.order_saga
            WHERE deadline_at < :now AND step <> 'DONE'
            ORDER BY deadline_at
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<UUID> lockDue(Instant now, int limit);
}
