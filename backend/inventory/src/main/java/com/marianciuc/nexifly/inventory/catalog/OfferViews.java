package com.marianciuc.nexifly.inventory.catalog;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.inventory.catalog.dto.SellerDtos;
import com.marianciuc.nexifly.inventory.common.Dec;
import com.marianciuc.nexifly.inventory.stock.StockView;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Maps offers to the seller-side {@code SellerOffer} DTO (batch-loading master products and stock). */
@Component
@Transactional(readOnly = true)
public class OfferViews {

    private final MasterProductRepository products;
    private final CategoryTree categoryTree;
    private final StockView stockView;

    public OfferViews(MasterProductRepository products, CategoryTree categoryTree, StockView stockView) {
        this.products = products;
        this.categoryTree = categoryTree;
        this.stockView = stockView;
    }

    /** Gross margin (P − C) / P in percent points, one decimal; 0 when P ≤ 0 (seller-pricing-math.ts#marginPct). */
    public static double marginPct(BigDecimal price, BigDecimal cost) {
        if (price == null || price.signum() <= 0 || cost == null) {
            return 0;
        }
        return Dec.pct1(price.subtract(cost).multiply(Dec.HUNDRED).divide(price, 6, RoundingMode.HALF_UP));
    }

    public SellerDtos.SellerOffer toSellerOffer(Offer offer) {
        return toSellerOffers(List.of(offer)).getFirst();
    }

    public List<SellerDtos.SellerOffer> toSellerOffers(Collection<Offer> offers) {
        if (offers.isEmpty()) {
            return List.of();
        }
        List<UUID> offerIds = offers.stream().map(Offer::getId).toList();
        Map<UUID, MasterProduct> masters = products.findAllById(offers.stream().map(Offer::getMasterProductId)
                        .collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(MasterProduct::getId, Function.identity()));
        Map<String, Category> cats = categoryTree.all();
        Map<UUID, StockView.OfferStock> stock = stockView.byOffer(offerIds);
        Map<UUID, StockView.OpenReservations> reservations = stockView.openReservations(offerIds);
        List<SellerDtos.SellerOffer> result = new ArrayList<>(offers.size());
        for (Offer o : offers) {
            MasterProduct mp = masters.get(o.getMasterProductId());
            StockView.OfferStock st = stock.get(o.getId());
            StockView.OpenReservations res = reservations.getOrDefault(o.getId(), StockView.OpenReservations.NONE);
            Map<String, String> attributes = new LinkedHashMap<>();
            if (mp != null) {
                attributes.putAll(mp.attributes());
            }
            attributes.putAll(o.attributes());
            result.add(new SellerDtos.SellerOffer(
                    o.getId().toString(),
                    o.getMasterProductId().toString(),
                    mp == null ? "" : mp.getName(),
                    mp == null || mp.getGtin() == null ? "" : mp.getGtin(),
                    o.getSku(),
                    mp == null ? "" : CategoryTree.label(cats, mp.getCategoryId()),
                    o.getUnit(),
                    Dec.money(o.getNetPrice()),
                    Dec.money(o.getUnitCost()),
                    marginPct(o.getNetPrice(), o.getUnitCost()),
                    st == null ? 0 : st.available(),
                    o.getStatus().name(),
                    mp != null && mp.getStatus() == MasterProductStatus.PROVISIONAL ? "PROVISIONAL" : "ACTIVE",
                    mp != null && mp.getStatus() == MasterProductStatus.PROVISIONAL && mp.getProvisionalUntil() != null
                            ? mp.getProvisionalUntil().toString() : null,
                    o.getPriceSource(),
                    o.tiers().stream().map(t -> new SellerDtos.PriceTierValue(t.minQty(), Dec.money(t.unitPrice()))).toList(),
                    o.getMoq(),
                    o.getMultiple(),
                    o.getBatchPolicy(),
                    st == null ? List.of() : st.warehouseIds().stream().map(UUID::toString).sorted().toList(),
                    attributes,
                    new SellerDtos.Reservations(res.orders(), res.quantity()),
                    o.getUpdatedAt() == null ? null : o.getUpdatedAt().toString()));
        }
        return result;
    }
}
