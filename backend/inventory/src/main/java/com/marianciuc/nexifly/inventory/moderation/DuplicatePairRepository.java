package com.marianciuc.nexifly.inventory.moderation;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface DuplicatePairRepository extends JpaRepository<DuplicatePair, UUID> {

    List<DuplicatePair> findAllByOrderByDetectedAtDesc();

    @Query("select count(p) > 0 from DuplicatePair p where (p.productAId = :a and p.productBId = :b) "
            + "or (p.productAId = :b and p.productBId = :a)")
    boolean existsPair(UUID a, UUID b);
}
