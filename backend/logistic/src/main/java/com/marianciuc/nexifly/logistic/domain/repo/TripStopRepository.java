package com.marianciuc.nexifly.logistic.domain.repo;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.domain.TripStopEn;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TripStopRepository extends JpaRepository<TripStopEn, UUID> {
    List<TripStopEn> findByTripIdOrderBySeq(UUID tripId);

    List<TripStopEn> findByTripIdInOrderBySeq(Collection<UUID> tripIds);
}
