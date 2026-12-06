package com.marianciuc.nexifly.inventory.trade.price;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TradePriceListItemRepository extends JpaRepository<TradePriceListItem, UUID> {

    List<TradePriceListItem> findByPriceListIdOrderByMinQtyAsc(UUID priceListId);

    /** The tiers of the given products only (price resolution). */
    List<TradePriceListItem> findByPriceListIdAndProductIdIn(UUID priceListId, Collection<UUID> productIds);

    List<TradePriceListItem> findByPriceListIdIn(Collection<UUID> priceListIds);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM TradePriceListItem i WHERE i.priceListId = :priceListId")
    void deleteByPriceListId(@Param("priceListId") UUID priceListId);
}
