package com.marianciuc.nexifly.orders.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.orders.config.OrdersProperties;
import com.marianciuc.nexifly.orders.domain.entity.PriceAgreementEn;
import com.marianciuc.nexifly.orders.repository.PriceAgreementRepository;

/** T-ORD-02 / T-ORD-11: server prices, tiers, contract price, VAT per line, commission min 1.00. */
class PricingServiceTest {

    static final UUID BUYER = UUID.fromString("00000000-0000-0000-0000-000000000010");
    static final UUID SELLER = UUID.fromString("00000000-0000-0000-0000-000000000020");

    static OfferInfo offer(String id, int moq, int step, OfferInfo.Tier... tiers) {
        return new OfferInfo(id, "mp-" + id, SELLER, "Agro-Pol", "Szczecin", "851", 80, "ACTIVE", List.of(tiers),
                "cennik", moq, step, "szt.", null, 1.0, "Produkt " + id, "590", null, null, new BigDecimal("14.80"), "wh-1");
    }

    PriceAgreementRepository agreements = mock(PriceAgreementRepository.class);
    OrdersProperties props = new OrdersProperties(48, null, null, null, null, null, null, 3, null, null,
            new BigDecimal("3"), new BigDecimal("1.00"), "", "", "", false, null);
    Clock clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC);

    PricingService service(OfferInfo... offers) {
        OfferCatalog catalog = (ids, buyer) -> java.util.Arrays.stream(offers)
                .collect(java.util.stream.Collectors.toMap(OfferInfo::id, o -> o));
        when(agreements.findByBuyerCompanyIdAndOfferIdIn(any(), any())).thenReturn(List.of());
        return new PricingService(catalog, agreements, props, clock);
    }

    @Test
    void tierPriceVatAndCommissionPerLine() {
        // note 35 §5.2: 120 × 17,90 (tier ≥ 100) = 2 148,00; VAT 494,04; commission 3 % = 64,44
        var s = service(offer("glue", 1, 1, new OfferInfo.Tier(1, new BigDecimal("18.50")),
                new OfferInfo.Tier(100, new BigDecimal("17.90"))));
        var lines = s.price(BUYER, List.of(new PricingService.LineInput("glue", 120)));
        var l = lines.getFirst();
        assertThat(l.unitPriceNet()).isEqualByComparingTo("17.90");
        assertThat(l.priceSource()).isEqualTo("prog");
        assertThat(l.lineNet()).isEqualByComparingTo("2148.00");
        assertThat(l.lineVat()).isEqualByComparingTo("494.04");
        assertThat(l.commissionNet()).isEqualByComparingTo("64.44");
    }

    @Test
    void baseTierKeepsDeclaredSourceAndCommissionHasMinimum() {
        var s = service(offer("cheap", 1, 1, new OfferInfo.Tier(1, new BigDecimal("2.00"))));
        var lines = s.price(BUYER, List.of(new PricingService.LineInput("cheap", 3)));
        assertThat(lines.getFirst().priceSource()).isEqualTo("cennik");
        assertThat(s.orderCommission(lines)).isEqualByComparingTo("1.00");
    }

    @Test
    void contractPriceWinsWhenQtyReachesMinimum() {
        var o = offer("npk", 1, 1, new OfferInfo.Tier(1, new BigDecimal("89.00")));
        OfferCatalog catalog = (ids, buyer) -> Map.of("npk", o);
        PriceAgreementEn a = new PriceAgreementEn();
        a.setSellerCompanyId(SELLER);
        a.setOfferId("npk");
        a.setAgreedPriceNet(new BigDecimal("84.50"));
        a.setMinQty(20);
        a.setValidFrom(LocalDate.of(2026, 1, 1));
        when(agreements.findByBuyerCompanyIdAndOfferIdIn(any(), any())).thenReturn(List.of(a));
        var s = new PricingService(catalog, agreements, props, clock);
        assertThat(s.price(BUYER, List.of(new PricingService.LineInput("npk", 20))).getFirst())
                .satisfies(l -> {
                    assertThat(l.unitPriceNet()).isEqualByComparingTo("84.50");
                    assertThat(l.priceSource()).isEqualTo("umowa");
                });
        assertThat(s.price(BUYER, List.of(new PricingService.LineInput("npk", 19))).getFirst().priceSource())
                .isEqualTo("cennik");
    }

    static PriceAgreementEn agreement(UUID seller, String price, LocalDate from, LocalDate to) {
        PriceAgreementEn a = new PriceAgreementEn();
        a.setSellerCompanyId(seller);
        a.setOfferId("npk");
        a.setAgreedPriceNet(new BigDecimal(price));
        a.setMinQty(1);
        a.setValidFrom(from);
        a.setValidTo(to);
        return a;
    }

    @Test
    void onlyTheOffersSellerAgreementActiveTodayApplyLatestPeriodWins() {
        var o = offer("npk", 1, 1, new OfferInfo.Tier(1, new BigDecimal("89.00")));
        OfferCatalog catalog = (ids, buyer) -> Map.of("npk", o);
        var s = new PricingService(catalog, agreements, props, clock);
        UUID other = UUID.randomUUID();
        // another seller's row for the same offer id is no contract for this offer
        when(agreements.findByBuyerCompanyIdAndOfferIdIn(any(), any()))
                .thenReturn(List.of(agreement(other, "10.00", LocalDate.of(2026, 1, 1), null)));
        assertThat(s.price(BUYER, List.of(new PricingService.LineInput("npk", 5))).getFirst().priceSource())
                .isEqualTo("cennik");
        // expired, future, and two active periods: the latest active start wins
        when(agreements.findByBuyerCompanyIdAndOfferIdIn(any(), any())).thenReturn(List.of(
                agreement(SELLER, "70.00", LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31)),
                agreement(SELLER, "86.00", LocalDate.of(2026, 1, 1), null),
                agreement(SELLER, "84.00", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)),
                agreement(SELLER, "60.00", LocalDate.of(2026, 12, 1), null)));
        assertThat(s.price(BUYER, List.of(new PricingService.LineInput("npk", 5))).getFirst())
                .satisfies(l -> {
                    assertThat(l.unitPriceNet()).isEqualByComparingTo("84.00");
                    assertThat(l.priceSource()).isEqualTo("umowa");
                });
    }

    @Test
    void moqAndStepAreEnforced() {
        var s = service(offer("pal", 10, 5, new OfferInfo.Tier(1, new BigDecimal("55.00"))));
        assertThatThrownBy(() -> s.price(BUYER, List.of(new PricingService.LineInput("pal", 12))))
                .isInstanceOf(DomainException.class)
                .satisfies(e -> assertThat(((DomainException) e).getCode()).isEqualTo("OFFER_QTY_RULE"));
        assertThat(s.price(BUYER, List.of(new PricingService.LineInput("pal", 15)))).hasSize(1);
    }

    @Test
    void ownOfferAndUnknownOfferAreRejected() {
        var s = service(offer("x", 1, 1, new OfferInfo.Tier(1, BigDecimal.TEN)));
        assertThatThrownBy(() -> s.price(SELLER, List.of(new PricingService.LineInput("x", 1))))
                .satisfies(e -> assertThat(((DomainException) e).getCode()).isEqualTo("ORDER_SELF_PURCHASE"));
        assertThatThrownBy(() -> s.price(BUYER, List.of(new PricingService.LineInput("nope", 1))))
                .satisfies(e -> assertThat(((DomainException) e).getCode()).isEqualTo("CATALOG_OFFER_UNKNOWN"));
    }
}
