package com.marianciuc.nexifly.analytics.forecast.service;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.marianciuc.nexifly.analytics.forecast.query.ForecastDao;
import com.marianciuc.nexifly.analytics.forecast.query.ForecastDao.ProductDim;

/**
 * SKU and name of products for the screens that need no inventory (prices, costs): the identity stored by earlier
 * runs, else the id itself. Never calls inventory (no whole-company snapshot for a label); reads only the company it
 * is given.
 */
@Component
class ProductNames {

    /** SKU and display name; the SKU is empty when the product identity is unknown. */
    record Name(String sku, String name) {
    }

    private final ForecastDao dao;

    ProductNames(ForecastDao dao) {
        this.dao = dao;
    }

    Map<UUID, Name> of(UUID companyId, Collection<UUID> productIds) {
        Map<UUID, Name> out = new HashMap<>();
        if (productIds.isEmpty()) {
            return out;
        }
        Map<UUID, ProductDim> dims = dao.productDims(companyId);
        for (UUID id : productIds) {
            ProductDim dim = dims.get(id);
            out.put(id, dim != null ? new Name(dim.sku(), dim.name()) : new Name("", id.toString()));
        }
        return out;
    }
}
