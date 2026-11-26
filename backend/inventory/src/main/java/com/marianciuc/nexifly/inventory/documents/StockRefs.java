package com.marianciuc.nexifly.inventory.documents;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.marianciuc.nexifly.inventory.catalog.MasterProduct;
import com.marianciuc.nexifly.inventory.catalog.MasterProductRepository;
import com.marianciuc.nexifly.inventory.catalog.Offer;
import com.marianciuc.nexifly.inventory.catalog.OfferRepository;
import com.marianciuc.nexifly.inventory.catalog.OfferStatus;
import com.marianciuc.nexifly.inventory.stock.Warehouse;
import com.marianciuc.nexifly.inventory.stock.WarehouseRepository;

/** Read-side reference data: the tenant's warehouses and the product names behind offers. */
@Component
public class StockRefs {

    /** Display data of the master product behind an offer. */
    public record ProductInfo(UUID offerId, UUID masterProductId, String name, String gtin, String unit,
                              BigDecimal weightKg) {
    }

    private final WarehouseRepository warehouses;
    private final OfferRepository offers;
    private final MasterProductRepository products;

    public StockRefs(WarehouseRepository warehouses, OfferRepository offers, MasterProductRepository products) {
        this.warehouses = warehouses;
        this.offers = offers;
        this.products = products;
    }

    public Map<UUID, Warehouse> warehouses(UUID companyId) {
        return warehouses.findByOwnerCompanyIdOrderByCodeAsc(companyId).stream()
                .collect(Collectors.toMap(Warehouse::getId, Function.identity(), (a, b) -> a, LinkedHashMap::new));
    }

    public Optional<Warehouse> ownWarehouse(UUID companyId, String code) {
        if (code == null || code.isBlank()) {
            return Optional.empty();
        }
        return warehouses.findByOwnerCompanyIdAndCode(companyId, code.trim());
    }

    public Map<UUID, ProductInfo> products(Collection<UUID> offerIds) {
        if (offerIds.isEmpty()) {
            return Map.of();
        }
        List<Offer> list = offers.findAllById(offerIds);
        Map<UUID, MasterProduct> masters = products.findAllById(list.stream().map(Offer::getMasterProductId).toList())
                .stream().collect(Collectors.toMap(MasterProduct::getId, Function.identity()));
        Map<UUID, ProductInfo> out = new HashMap<>();
        for (Offer o : list) {
            out.put(o.getId(), info(o, masters.get(o.getMasterProductId())));
        }
        return out;
    }

    /** Every offer of the seller with its product (PZ/PW line → offer resolution). */
    public List<ProductInfo> sellerProducts(UUID sellerCompanyId) {
        List<Offer> list = offers.findBySellerCompanyId(sellerCompanyId).stream()
                .sorted((a, b) -> Boolean.compare(a.getStatus() != OfferStatus.ACTIVE, b.getStatus() != OfferStatus.ACTIVE))
                .toList();
        Map<UUID, MasterProduct> masters = products.findAllById(list.stream().map(Offer::getMasterProductId).toList())
                .stream().collect(Collectors.toMap(MasterProduct::getId, Function.identity()));
        return list.stream().map(o -> info(o, masters.get(o.getMasterProductId()))).toList();
    }

    /** Matches a document line to a seller offer: GTIN first, then the product name (case/space-insensitive). */
    public static Optional<ProductInfo> match(List<ProductInfo> candidates, String gtin, String productName,
                                              String shortName) {
        if (gtin != null && !gtin.isBlank()) {
            Optional<ProductInfo> byGtin = candidates.stream().filter(p -> gtin.trim().equals(p.gtin())).findFirst();
            if (byGtin.isPresent()) {
                return byGtin;
            }
        }
        for (String name : new String[]{productName, shortName}) {
            String key = norm(name);
            if (key.isEmpty()) {
                continue;
            }
            Optional<ProductInfo> byName = candidates.stream().filter(p -> norm(p.name()).equals(key)).findFirst();
            if (byName.isPresent()) {
                return byName;
            }
        }
        return Optional.empty();
    }

    static String norm(String value) {
        return value == null ? "" : value.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    private static ProductInfo info(Offer offer, MasterProduct master) {
        return new ProductInfo(offer.getId(), offer.getMasterProductId(),
                master == null ? offer.getSku() : master.getName(),
                master == null ? null : master.getGtin(),
                offer.getUnit() == null ? "szt." : offer.getUnit(),
                offer.getWeightKg() == null ? BigDecimal.ZERO : offer.getWeightKg());
    }
}
