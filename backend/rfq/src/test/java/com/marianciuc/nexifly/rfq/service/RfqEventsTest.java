package com.marianciuc.nexifly.rfq.service;

import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import com.marianciuc.nexifly.rfq.domain.Award;
import com.marianciuc.nexifly.rfq.domain.Bid;
import com.marianciuc.nexifly.rfq.domain.Counter;
import com.marianciuc.nexifly.rfq.domain.Rfq;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.marianciuc.nexifly.rfq.service.RfqFixtures.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * Events on {@code rfq-events} through the outbox (note 23 §8): key = rfqId, tenant = buyer. T-RFQ-09: the target
 * price never leaves rfq in {@code RfqPublished} while HIDDEN; T-RFQ-07: {@code RfqAwarded} v2 per award.
 */
class RfqEventsTest {

    OutboxWriter outbox = mock(OutboxWriter.class);
    RfqEvents events = new RfqEvents(outbox);
    Rfq rfq;

    @BeforeEach
    void setUp() {
        rfq = closedRfq(true);
        rfq.setScope("PUBLIC");
        rfq.getLines().getFirst().setCategory("Opakowania › Folie");
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> payload(String type, int version) {
        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(outbox).write(eq(RfqEvents.AGGREGATE), eq(rfq.getId()), eq(RfqEvents.TOPIC), eq(type), eq(version),
                eq(BUYER), captor.capture());
        Map<String, Object> p = (Map<String, Object>) captor.getValue();
        assertThat(p).containsEntry("rfqId", rfq.getId()).containsEntry("rfqNumber", rfq.getNumber())
                .containsEntry("buyerCompanyId", BUYER);
        return p;
    }

    @Test
    @SuppressWarnings("unchecked")
    void T_RFQ_09_publishedHidesTheTargetPriceUnlessVisible() {
        events.published(rfq, null);
        Map<String, Object> p = payload("RfqPublished", 1);
        assertThat(p).containsEntry("matchedSellerIds", List.of());
        assertThat(p).containsEntry("visibility", "PUBLIC").containsEntry("public", true)
                .containsEntry("targetPriceVisible", false);
        assertThat((java.util.Set<String>) p.get("categories")).containsExactly("opakowania");
        List<Map<String, Object>> lines = (List<Map<String, Object>>) p.get("lines");
        assertThat(lines).hasSize(3).allSatisfy(l -> assertThat(l.get("targetUnitPriceNet")).isNull());
        assertThat(lines.get(2)).containsEntry("type", "FREE_TEXT");
        assertThat(lines.getFirst()).containsEntry("type", "CATALOG").containsEntry("requiredBy", "2026-12-03");
    }

    @Test
    @SuppressWarnings("unchecked")
    void publishedCarriesTheTargetPriceWhenVisibleAndNoDateWithoutDeliveryBy() {
        rfq.setTargetPriceVisible(true);
        rfq.setDeliveryBy(null);
        rfq.setScope("CATEGORIES");
        events.published(rfq, List.of(A));
        Map<String, Object> p = payload("RfqPublished", 1);
        assertThat(p).containsEntry("public", false).containsEntry("matchedSellerIds", List.of(A));
        Map<String, Object> first = ((List<Map<String, Object>>) p.get("lines")).getFirst();
        assertThat(first.get("targetUnitPriceNet")).isEqualTo(Map.of("amount", "17.50", "currency", "PLN"));
        assertThat(first.get("requiredBy")).isNull();
    }

    @Test
    void bidSubmittedAndWithdrawn() {
        Bid bid = bid(rfq, A, Bid.SUBMITTED, "L1", "17.20", 400, "L2", "0.00", 0);
        bid.setRevision(2);
        events.bidSubmitted(rfq, bid, 688_000);
        Map<String, Object> p = payload("BidSubmitted", 1);
        assertThat(p).containsEntry("revision", 2).containsEntry("linesCovered", 1)
                .containsEntry("goodsNet", Map.of("amount", "6880.00", "currency", "PLN"));

        events.bidWithdrawn(rfq, bid);
        assertThat(payload("BidWithdrawn", 1)).containsEntry("bidId", bid.getId()).containsEntry("sellerCompanyId", A);
    }

    @Test
    @SuppressWarnings("unchecked")
    void counterSentAndAnswered() {
        Counter c = new Counter();
        c.setId(UUID.randomUUID());
        c.setBidId(UUID.randomUUID());
        c.setSellerCompanyId(A);
        c.setDueAt(NOW.plus(Duration.ofHours(48)));
        c.setLines(List.of(new Counter.Line("L2", "Line L2", "12.50", "12.00", BigDecimal.TEN, "10.000")));
        events.counterSent(rfq, c);
        Map<String, Object> sent = payload("CounterOfferSent", 1);
        assertThat(sent).containsEntry("expiresAt", c.getDueAt());
        assertThat((List<Map<String, Object>>) sent.get("lines")).containsExactly(Map.of("rfqLineId", "L2",
                "requestedUnitPriceNet", Map.of("amount", "12.00", "currency", "PLN")));

        events.counterAnswered(rfq, c, "EXPIRED", null);
        assertThat(payload("CounterOfferAnswered", 1)).containsEntry("decision", "EXPIRED")
                .containsEntry("newRevision", null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void T_RFQ_07_awardedV2CarriesOneLinePerAwardedRfqLine() {
        rfq.setDeliveryLocationId("loc-1");
        Award a = new Award();
        a.setId(UUID.randomUUID());
        a.setBidId(UUID.randomUUID());
        a.setSellerCompanyId(A);
        a.setCreatedAt(NOW);
        a.setWindowStart(NOW);
        a.setWindowEnd(NOW.plus(Duration.ofHours(4)));
        a.setGoodsNet("6880.00");
        a.setDeliveryNet("420.00");
        a.getLines().add(new Award.Line("L1", "of-1", "mp-1", "SKU-1", "Folia", " ", "szt.", BigDecimal.valueOf(400),
                "17.20", "6880.00", null));
        a.getLines().add(new Award.Line("L2", "of-2", "mp-2", null, "Taśma", "5901234000017", "szt.", BigDecimal.TEN,
                "12.00", "120.00", "12.50"));
        events.awarded(rfq, a, "PerItem", List.of(B));
        Map<String, Object> p = payload("RfqAwarded", 2);
        assertThat(p).containsEntry("notAwardedSellerIds", List.of(B));
        assertThat(p).containsEntry("awardId", a.getId()).containsEntry("mode", "PerItem")
                .containsEntry("deliveryLocationId", "loc-1").containsEntry("requiredBy", "2026-12-03")
                .containsEntry("deliveryPriceNet", Map.of("amount", "420.00", "currency", "PLN"));
        List<Map<String, Object>> lines = (List<Map<String, Object>>) p.get("lines");
        assertThat(lines.getFirst()).containsEntry("gtin", null).containsEntry("targetUnitPriceNet", null)
                .containsEntry("productId", "mp-1").containsEntry("vatRate", 23);
        assertThat(lines.get(1)).containsEntry("gtin", "5901234000017")
                .containsEntry("targetUnitPriceNet", Map.of("amount", "12.50", "currency", "PLN"));

        rfq.setDeliveryBy(null);
        a.getLines().clear();
        a.getLines().add(new Award.Line("L1", "of-1", "mp-1", "SKU-1", "Folia", null, "szt.", BigDecimal.ONE,
                "1.00", "1.00", null));
        events.awarded(rfq, a, "Total", null);
        verify(outbox, org.mockito.Mockito.times(2)).write(any(), any(), any(), eq("RfqAwarded"), anyInt(), any(), any());
    }

    @Test
    void earlyCloseNamesTheBiddersAndTheInvitedSellers() {
        rfq.getInvitedSellerIds().clear();
        rfq.getInvitedSellerIds().add(A.toString());
        events.closed(rfq, "BUYER", List.of(A));
        assertThat(payload("RfqClosed", 1)).containsEntry("reason", "BUYER")
                .containsEntry("notifiedSellerIds", List.of(A))
                .containsEntry("invitedSellerIds", List.of(A.toString()));
    }

    @Test
    void closedAndCancelled() {
        events.closed(rfq, "DEADLINE");
        assertThat(payload("RfqClosed", 1)).containsEntry("reason", "DEADLINE");

        events.cancelled(rfq, List.of(A));
        assertThat(payload("RfqCancelled", 1)).containsEntry("reason", null).containsEntry("message", null)
                .containsEntry("notifiedSellerIds", List.of(A));
    }

    @Test
    void cancelledWithReason() {
        rfq.setCancel(new Rfq.Cancel("BUDGET", "no money", NOW));
        events.cancelled(rfq, List.of());
        assertThat(payload("RfqCancelled", 1)).containsEntry("reason", "BUDGET").containsEntry("message", "no money");
    }

    @Test
    void moneyIsNullForMissingOrNegativeAmounts() {
        assertThat(RfqEvents.money(null, rfq)).isNull();
        assertThat(RfqEvents.money("-1", rfq)).isNull();
        rfq.setCurrency("EUR");
        assertThat(RfqEvents.money("1,5", rfq)).isEqualTo(Map.of("amount", "1.50", "currency", "EUR"));
    }
}
