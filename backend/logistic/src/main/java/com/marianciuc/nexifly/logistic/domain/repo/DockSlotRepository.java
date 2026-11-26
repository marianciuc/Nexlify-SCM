package com.marianciuc.nexifly.logistic.domain.repo;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.domain.DockSlotEn;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DockSlotRepository extends JpaRepository<DockSlotEn, UUID> {
    List<DockSlotEn> findByCarrierCompanyIdAndSlotDateOrderByStartAt(UUID carrier, LocalDate date);

    List<DockSlotEn> findByWarehouseOwnerIdAndSlotDateOrderByStartAt(UUID owner, LocalDate date);

    List<DockSlotEn> findByWarehouseOwnerIdAndSlotDateGreaterThanEqualOrderBySlotDateAscStartAtAsc(UUID owner,
                                                                                                   LocalDate from);

    List<DockSlotEn> findByTripId(UUID tripId);
}
