package com.marianciuc.nexifly.inventory.catalog;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface OfferPriceHistoryRepository extends JpaRepository<OfferPriceHistory, UUID> {

    List<OfferPriceHistory> findByOfferIdOrderByAtAsc(UUID offerId);
}
