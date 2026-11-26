package com.marianciuc.nexifly.inventory.documents;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface StocktakeRepository extends JpaRepository<Stocktake, UUID> {

    List<Stocktake> findByOwnerCompanyIdOrderByStartedAtDesc(UUID ownerCompanyId);

    Optional<Stocktake> findByOwnerCompanyIdAndNumber(UUID ownerCompanyId, String number);

    @Query("SELECT s.id FROM Stocktake s WHERE s.ownerCompanyId = :ownerCompanyId AND s.number = :number")
    Optional<UUID> idByNumber(UUID ownerCompanyId, String number);

    @Query(value = "SELECT * FROM stocktakes WHERE id = :id FOR UPDATE", nativeQuery = true)
    Optional<Stocktake> lockById(UUID id);
}
