package com.marianciuc.nexifly.inventory.documents;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface StockDocumentRepository extends JpaRepository<StockDocument, UUID> {

    List<StockDocument> findByOwnerCompanyId(UUID ownerCompanyId);

    Optional<StockDocument> findByIdAndOwnerCompanyId(UUID id, UUID ownerCompanyId);

    Optional<StockDocument> findByOwnerCompanyIdAndNumber(UUID ownerCompanyId, String number);

    List<StockDocument> findByOwnerCompanyIdAndNumberIn(UUID ownerCompanyId, Collection<String> numbers);

    List<StockDocument> findByOwnerCompanyIdAndRefDocNo(UUID ownerCompanyId, String refDocNo);

    @Query("SELECT d.id FROM StockDocument d WHERE d.ownerCompanyId = :ownerCompanyId AND d.number = :number")
    Optional<UUID> idByNumber(UUID ownerCompanyId, String number);

    @Query(value = "SELECT * FROM stock_documents WHERE id = :id FOR UPDATE", nativeQuery = true)
    Optional<StockDocument> lockById(UUID id);
}
