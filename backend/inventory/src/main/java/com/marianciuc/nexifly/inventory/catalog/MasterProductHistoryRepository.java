package com.marianciuc.nexifly.inventory.catalog;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface MasterProductHistoryRepository extends JpaRepository<MasterProductHistory, UUID> {

    List<MasterProductHistory> findByProductIdOrderByAtAsc(UUID productId);
}
