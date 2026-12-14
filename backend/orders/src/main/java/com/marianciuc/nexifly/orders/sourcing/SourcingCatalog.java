package com.marianciuc.nexifly.orders.sourcing;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Sourcing options of the sellers' warehouses (inventory {@code POST /api/v1/catalog/pricing/quote}, vault 39 §2.1).
 * Never throws: an unavailable inventory yields an empty map and checkout falls back to ADR-012 (no preference).
 */
public interface SourcingCatalog {

    record Line(String offerId, int qty) {
    }

    /** @param distanceKm Haversine to the drop-off (inventory), {@code null} without geo */
    record Warehouse(String warehouseId, String code, String name, Double distanceKm) {
        public Warehouse(String warehouseId, String code, String name) {
            this(warehouseId, code, name, null);
        }
    }

    record Allocation(String warehouseId, String offerId, int qty) {
    }

    /** One warehouse subset covering all lines of a seller, as proposed by inventory (rank 1 = single warehouse). */
    record Candidate(int rank, List<Warehouse> warehouses, List<Allocation> allocation) {
    }

    /** @return sellerCompanyId → candidates (absent/empty: no option covers the lines or inventory is down) */
    Map<UUID, List<Candidate>> options(List<Line> lines, Double dropOffLat, Double dropOffLon);
}
