package com.marianciuc.nexifly.inventory.documents;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface StocktakeLineRepository extends JpaRepository<StocktakeLine, UUID> {

    List<StocktakeLine> findByStocktakeIdOrderByLineNo(UUID stocktakeId);

    List<StocktakeLine> findByStocktakeIdInOrderByLineNo(Collection<UUID> stocktakeIds);
}
