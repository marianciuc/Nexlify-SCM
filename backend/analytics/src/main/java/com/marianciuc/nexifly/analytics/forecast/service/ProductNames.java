package com.marianciuc.nexifly.analytics.forecast.service;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.marianciuc.nexifly.analytics.forecast.inventory.InventorySnapshot;
import com.marianciuc.nexifly.analytics.forecast.inventory.InventorySnapshotClient;
import com.marianciuc.nexifly.analytics.forecast.query.ForecastDao;
import com.marianciuc.nexifly.analytics.forecast.query.ForecastDao.ProductDim;
import com.marianciuc.nexifly.commons.error.DomainException;

/**
 * SKU and name of products for the screens that work without a forecast run: the identity stored by earlier runs, the
 * live snapshot for the rest, and the id itself when inventory cannot say (the numbers are never held back for a
 * name). Reads only the company it is given; never call it inside a database transaction.
 */
@Component
class ProductNames {

    /** SKU and display name; the SKU is empty when the product is unknown. */
    record Name(String sku, String name) {
    }

    private final ForecastDao dao;
    private final InventorySnapshotClient inventory;

    ProductNames(ForecastDao dao, InventorySnapshotClient inventory) {
        this.dao = dao;
        this.inventory = inventory;
    }

    Map<UUID, Name> of(UUID companyId, Collection<UUID> productIds) {
        Map<UUID, Name> out = new HashMap<>();
        if (productIds.isEmpty()) {
            return out;
        }
        Map<UUID, ProductDim> dims = dao.productDims(companyId);
        for (UUID id : productIds) {
            ProductDim dim = dims.get(id);
            if (dim != null) {
                out.put(id, new Name(dim.sku(), dim.name()));
            }
        }
        if (out.size() < productIds.stream().distinct().count()) {
            fromSnapshot(companyId, productIds, out);
        }
        for (UUID id : productIds) {
            out.putIfAbsent(id, new Name("", id.toString()));
        }
        return out;
    }

    private void fromSnapshot(UUID companyId, Collection<UUID> productIds, Map<UUID, Name> out) {
        try {
            InventorySnapshot snapshot = inventory.snapshot(companyId);
            if (snapshot == null || snapshot.products() == null) {
                return;
            }
            for (InventorySnapshot.ProductStock p : snapshot.products()) {
                if (productIds.contains(p.productId())) {
                    out.putIfAbsent(p.productId(), new Name(p.sku(), p.name()));
                }
            }
        } catch (DomainException e) {
            // inventory is down: the ids stand in for the names
        }
    }
}
