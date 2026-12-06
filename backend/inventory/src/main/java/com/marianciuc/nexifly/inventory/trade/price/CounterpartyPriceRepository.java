package com.marianciuc.nexifly.inventory.trade.price;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CounterpartyPriceRepository extends JpaRepository<CounterpartyPrice, UUID> {

    List<CounterpartyPrice> findByCounterpartyId(UUID counterpartyId);

    /** The prices of the given products only (price resolution). */
    List<CounterpartyPrice> findByCounterpartyIdAndProductIdIn(UUID counterpartyId,
                                                                java.util.Collection<UUID> productIds);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM CounterpartyPrice p WHERE p.counterpartyId = :counterpartyId")
    void deleteByCounterpartyId(@Param("counterpartyId") UUID counterpartyId);
}
