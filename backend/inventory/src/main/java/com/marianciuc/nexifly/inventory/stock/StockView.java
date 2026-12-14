package com.marianciuc.nexifly.inventory.stock;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Read-side stock aggregates per offer (available, warehouses, open reservations). */
@Component
@Transactional(readOnly = true)
public class StockView {

    public record OfferStock(int onHand, int reserved, int blocked, int available, Set<UUID> warehouseIds,
                             Set<UUID> warehousesWithStock) {
        static final OfferStock EMPTY = new OfferStock(0, 0, 0, 0, Set.of(), Set.of());
    }

    public record OpenReservations(int orders, int quantity) {
        public static final OpenReservations NONE = new OpenReservations(0, 0);
    }

    private final BatchRepository batches;
    private final ReservationLineRepository reservationLines;

    public StockView(BatchRepository batches, ReservationLineRepository reservationLines) {
        this.batches = batches;
        this.reservationLines = reservationLines;
    }

    public Map<UUID, OfferStock> byOffer(Collection<UUID> offerIds) {
        if (offerIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, List<Batch>> grouped = batches.findByOfferIdIn(offerIds).stream()
                .collect(Collectors.groupingBy(Batch::getOfferId));
        Map<UUID, OfferStock> result = new HashMap<>();
        for (UUID offerId : offerIds) {
            List<Batch> list = grouped.getOrDefault(offerId, List.of());
            result.put(offerId, new OfferStock(
                    list.stream().mapToInt(Batch::getOnHand).sum(),
                    list.stream().mapToInt(Batch::getReserved).sum(),
                    list.stream().mapToInt(Batch::getBlocked).sum(),
                    list.stream().mapToInt(Batch::available).sum(),
                    list.stream().map(Batch::getWarehouseId).collect(Collectors.toSet()),
                    list.stream().filter(b -> b.available() > 0).map(Batch::getWarehouseId).collect(Collectors.toSet())));
        }
        return result;
    }

    public OfferStock ofOffer(UUID offerId) {
        return byOffer(List.of(offerId)).getOrDefault(offerId, OfferStock.EMPTY);
    }

    public Map<UUID, OpenReservations> openReservations(Collection<UUID> offerIds) {
        if (offerIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, OpenReservations> result = new HashMap<>();
        for (Object[] row : reservationLines.openByOffer(offerIds, ReservationLineRepository.HOLDING)) {
            result.put((UUID) row[0], new OpenReservations(((Number) row[1]).intValue(), ((Number) row[2]).intValue()));
        }
        return result;
    }
}
