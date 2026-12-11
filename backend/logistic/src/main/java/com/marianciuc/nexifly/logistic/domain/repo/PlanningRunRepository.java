package com.marianciuc.nexifly.logistic.domain.repo;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.domain.Enums.RunStatus;
import com.marianciuc.nexifly.logistic.domain.PlanningRunEn;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface PlanningRunRepository extends JpaRepository<PlanningRunEn, Long> {
    List<PlanningRunEn> findByCarrierCompanyIdOrderByIdDesc(UUID carrier);

    java.util.Optional<PlanningRunEn> findFirstByCarrierCompanyIdOrderByIdDesc(UUID carrier);

    List<PlanningRunEn> findByCarrierCompanyIdAndDeliveryDateAndStatusIn(UUID carrier, LocalDate date,
                                                                        Collection<RunStatus> statuses);

    List<PlanningRunEn> findByCarrierCompanyIdAndStatusAndDeliveryDateBetweenOrderByDeliveryDate(
            UUID carrier, RunStatus status, LocalDate from, LocalDate to);

    @Query(value = "SELECT nextval('planning_run_seq')", nativeQuery = true)
    long nextId();
}
