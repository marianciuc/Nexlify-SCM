package com.marianciuc.nexifly.inventory.transfer;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface StockTransferLineRepository extends JpaRepository<StockTransferLine, UUID> {

    List<StockTransferLine> findByTransferIdOrderBySeqAsc(UUID transferId);

    List<StockTransferLine> findByTransferIdIn(Collection<UUID> transferIds);
}
