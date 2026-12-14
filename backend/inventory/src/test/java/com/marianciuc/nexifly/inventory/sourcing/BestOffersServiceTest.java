package com.marianciuc.nexifly.inventory.sourcing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.inventory.catalog.BuyerCatalogService;
import com.marianciuc.nexifly.inventory.catalog.dto.BuyerCatalogDtos.MasterProduct;
import com.marianciuc.nexifly.inventory.catalog.dto.BuyerCatalogDtos.OfferTier;
import com.marianciuc.nexifly.inventory.catalog.dto.BuyerCatalogDtos.ProductOffer;
import com.marianciuc.nexifly.inventory.catalog.dto.BuyerCatalogDtos.SellerSummary;

/** best-offers with the orders facade answering (buyer price + per-seller delivery quote) and without it. */
class BestOffersServiceTest {

    static ProductOffer offer(String id, String seller, int score, int moq, String... tiers) {
        List<OfferTier> t = new ArrayList<>();
        for (int i = 0; i < tiers.length; i += 2) t.add(new OfferTier(Integer.parseInt(tiers[i]), tiers[i + 1]));
        return new ProductOffer(id, "mp-klej", new SellerSummary(seller, seller, "", "", score, 1, true), "ACTIVE", t,
                "bazowa", moq, 1, 1000, "worek", "2026-11-30", 25, null, null, null, null, null, null, null);
    }

    static MasterProduct product(List<ProductOffer> offers) {
        return new MasterProduct("mp-klej", "Klej C1T 25 kg", "", "chemicals", List.of("Chemia"), "ACTIVE", null,
                List.of(), 0, offers, 2);
    }

    final BuyerCatalogService catalog = mock(BuyerCatalogService.class);
    final List<ProductOffer> offers = List.of(
            offer("A", "agro", 90, 1, "1", "19.00", "100", "17.90"),
            offer("B", "mega", 85, 1, "1", "17.50"),
            offer("BIG", "big", 85, 500, "1", "15.00"));

    @Test
    void quotesFromOrdersGiveTheLandedRankingOfNote39() {
        when(catalog.product("mp-klej")).thenReturn(product(offers));
        DeliveryComparison orders = (loc, lines) -> {
            assertThat(loc).isEqualTo("loc-1");
            assertThat(lines).extracting(DeliveryComparison.Line::offerId).containsExactly("A", "B"); // BIG: MOQ 500
            return Map.of(
                    "A", new DeliveryComparison.Quote("A", new BigDecimal("17.90"), "prog", new BigDecimal("596.27"),
                            false, LocalDate.parse("2026-11-30"), null),
                    "B", new DeliveryComparison.Quote("B", new BigDecimal("17.50"), "bazowa", new BigDecimal("780.00"),
                            true, LocalDate.parse("2026-12-01"), null));
        };
        BestOffersService.BestOffers r = new BestOffersService(catalog, orders).bestOffers("mp-klej", 120, "loc-1", null);

        assertThat(r.deliveryQuoted()).isTrue();
        assertThat(r.offers()).extracting(o -> o.offer().id() + "|" + o.landedUnitPrice() + "|" + o.best())
                .containsExactly("A|22.87|true", "B|24.00|false");
        assertThat(r.offers().getFirst().deliveryPriceNet()).isEqualTo("596.27");
        assertThat(r.offers().getFirst().goodsNet()).isEqualTo("2148.00");
        assertThat(r.offers().get(1).deliveryFallback()).isTrue();
        assertThat(r.excluded()).singleElement().satisfies(e -> {
            assertThat(e.offerId()).isEqualTo("BIG");
            assertThat(e.reason()).isEqualTo("OFFER_QTY_RULE");
        });
    }

    @Test
    void withoutOrdersTheTierPriceRanksAndDeliveryIsNotQuoted() {
        when(catalog.product("mp-klej")).thenReturn(product(offers));
        BestOffersService.BestOffers r = new BestOffersService(catalog, (loc, lines) -> Map.of())
                .bestOffers("mp-klej", 120, null, "2026-12-15");
        assertThat(r.deliveryQuoted()).isFalse();
        assertThat(r.requiredBy()).isEqualTo("2026-12-15");
        // tier ≥ 100 → 17,90 for A; B 17,50 is cheaper without delivery
        assertThat(r.offers()).extracting(o -> o.offer().id() + "|" + o.unitPrice() + "|" + o.deliveryPriceNet())
                .containsExactly("B|17.50|null", "A|17.90|null");
    }
}
