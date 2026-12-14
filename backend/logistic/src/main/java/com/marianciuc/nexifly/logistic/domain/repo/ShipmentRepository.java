package com.marianciuc.nexifly.logistic.domain.repo;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentKind;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentStatus;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ShipmentRepository extends JpaRepository<ShipmentEn, UUID> {
    List<ShipmentEn> findByCarrierCompanyIdAndStatusAndPoolDateOrderByNumber(UUID carrier, ShipmentStatus status,
                                                                            LocalDate poolDate);

    List<ShipmentEn> findByCarrierCompanyIdAndKindInAndStatusInOrderByPoolDateAscNumberAsc(
            UUID carrier, Collection<ShipmentKind> kinds, Collection<ShipmentStatus> statuses);

    List<ShipmentEn> findByCarrierCompanyIdAndKindOrderByPoolDateDescNumberAsc(UUID carrier, ShipmentKind kind);

    List<ShipmentEn> findByOrderIdOrderByCreatedAt(UUID orderId);

    Optional<ShipmentEn> findByOrderIdAndWarehouseId(UUID orderId, UUID warehouseId);

    List<ShipmentEn> findByTripId(UUID tripId);

    List<ShipmentEn> findByIdIn(Collection<UUID> ids);

    List<ShipmentEn> findByCarrierCompanyIdAndStatusIn(UUID carrier, Collection<ShipmentStatus> statuses);

    Optional<ShipmentEn> findByCarrierCompanyIdAndNumber(UUID carrierCompanyId, String number);

    Optional<ShipmentEn> findBySalesOrderId(UUID salesOrderId);

    Optional<ShipmentEn> findFirstByDropoffLocationIdOrderByCreatedAtDesc(UUID locationId);

    Optional<ShipmentEn> findFirstByBuyerCompanyIdOrderByCreatedAtDesc(UUID buyerCompanyId);
}
