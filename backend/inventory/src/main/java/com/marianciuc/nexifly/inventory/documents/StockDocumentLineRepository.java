package com.marianciuc.nexifly.inventory.documents;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface StockDocumentLineRepository extends JpaRepository<StockDocumentLine, UUID> {

    List<StockDocumentLine> findByDocumentIdOrderByLineNo(UUID documentId);

    List<StockDocumentLine> findByDocumentIdInOrderByLineNo(Collection<UUID> documentIds);

    @Modifying(flushAutomatically = true, clearAutomatically = false)
    @Query("DELETE FROM StockDocumentLine l WHERE l.documentId = :documentId")
    void deleteByDocument(UUID documentId);
}
