package com.marianciuc.nexifly.logistic.domain.repo;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TripRepository extends JpaRepository<TripEn, UUID> {
    Optional<TripEn> findByCarrierCompanyIdAndNumber(UUID carrierCompanyId, String number);

    List<TripEn> findByRunIdOrderByRouteSlot(Long runId);

    List<TripEn> findByCarrierCompanyIdAndStatusNotOrderByTripDateDescNumberAsc(UUID carrier, TripStatus status);

    List<TripEn> findByCarrierCompanyIdAndTripDateAndStatusIn(UUID carrier, LocalDate date,
                                                            Collection<TripStatus> statuses);

    List<TripEn> findByCarrierCompanyIdAndStatusIn(UUID carrier, Collection<TripStatus> statuses);

    List<TripEn> findByDriverIdAndTripDateAndStatusInOrderByStartTime(UUID driverId, LocalDate date,
                                                                    Collection<TripStatus> statuses);

    List<TripEn> findByVehicleIdOrderByTripDateDesc(UUID vehicleId);

    List<TripEn> findByCarrierCompanyIdAndStatusAndTripDateBetween(UUID carrier, TripStatus status,
                                                                  LocalDate from, LocalDate to);
}
