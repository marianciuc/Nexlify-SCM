package com.marianciuc.nexifly.rfq.messaging;

import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.rfq.domain.Award;
import com.marianciuc.nexifly.rfq.domain.Bid;
import com.marianciuc.nexifly.rfq.domain.Rfq;
import com.marianciuc.nexifly.rfq.store.DirectoryStore;
import com.marianciuc.nexifly.rfq.store.RfqStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Projection updaters: award ↔ order linkage, failed award re-opens lines, directory, idempotent dispatch. */
class RfqProjectionsTest {

    RfqStore store = mock(RfqStore.class);
    DirectoryStore directory = mock(DirectoryStore.class);
    RfqProjections projections = new RfqProjections(store, directory, Clock.fixed(Instant.parse("2026-11-26T10:00:00Z"), ZoneOffset.UTC));
    JsonMapper mapper = JsonMapper.builder().build();
    Award award;
    Rfq rfq;

    @BeforeEach
    void setUp() {
        rfq = new Rfq();
        rfq.setId(UUID.randomUUID());
        rfq.setAward(new Rfq.AwardResult());
        award = new Award();
        award.setId(UUID.randomUUID());
        award.setRfqId(rfq.getId());
        award.setBidId(UUID.randomUUID());
        award.getLines().add(new Award.Line("L1", "o", "p", "sku", "n", null, "szt.", BigDecimal.TEN, "1.00", "10.00", null));
        when(store.findAwardForUpdate(award.getId())).thenReturn(Optional.of(award));
        when(store.findRfqForUpdate(rfq.getId())).thenReturn(Optional.of(rfq));
        when(store.findBid(any())).thenReturn(Optional.of(new Bid()));
        when(store.awardsOfRfq(rfq.getId())).thenReturn(List.of(award));
    }

    @Test
    void orderSubmittedLinksTheAward() {
        UUID orderId = UUID.randomUUID();
        boolean applied = projections.apply("OrderSubmitted", mapper.readTree("""
                {"orderId":"%s","orderNumber":"ZAM/2026/11/0500","rfqAwardId":"%s","source":"RFQ"}"""
                .formatted(orderId, award.getId())));
        assertThat(applied).isTrue();
        assertThat(award.getStatus()).isEqualTo(Award.ORDER_CREATED);
        assertThat(award.getOrderId()).isEqualTo(orderId);
        assertThat(award.getOrderNumber()).isEqualTo("ZAM/2026/11/0500");
        verify(store).saveAward(award);
    }

    @Test
    void checkoutOrdersAreIgnored() {
        assertThat(projections.apply("OrderSubmitted", mapper.readTree("{\"orderId\":\"%s\"}".formatted(UUID.randomUUID()))))
                .isFalse();
        verify(store, never()).saveAward(any());
    }

    @Test
    void outOfStockCancellationFailsTheAwardAndReopensItsLines() {
        projections.apply("OrderCancelled", mapper.readTree("""
                {"orderId":"%s","rfqAwardId":"%s","reason":"OUT_OF_STOCK"}""".formatted(UUID.randomUUID(), award.getId())));
        assertThat(award.getStatus()).isEqualTo(Award.FAILED);
        assertThat(award.getOrderStatus()).isEqualTo("CANCELLED_OUT_OF_STOCK");
        assertThat(rfq.getAward().getFailedLineIds()).containsExactly("L1");
        verify(store).updateRfq(rfq);
    }

    /** Split L1 (A 10 + B 5): A's order is out of stock → L1 OPEN again, B's 5 still held (flow 43 §5). */
    @Test
    void failedSplitLegReopensTheLineAndKeepsTheOtherLegsQuantity() {
        Rfq.RfqLine l1 = new Rfq.RfqLine();
        l1.setId("L1");
        l1.setQuantity(new BigDecimal("15"));
        l1.setAwardStatus(Rfq.LINE_AWARDED);
        l1.setAwardedQuantity(new BigDecimal("15"));
        rfq.getLines().add(l1);
        Award other = new Award();
        other.setId(UUID.randomUUID());
        other.setRfqId(rfq.getId());
        other.setBidId(UUID.randomUUID());
        other.getLines().add(new Award.Line("L1", "o2", "p", "sku", "n", null, "szt.", new BigDecimal("5"), "1.00", "5.00", null));
        when(store.awardsOfRfq(rfq.getId())).thenReturn(List.of(award, other));

        projections.apply("OrderCancelled", mapper.readTree("""
                {"orderId":"%s","rfqAwardId":"%s","reason":"OUT_OF_STOCK"}""".formatted(UUID.randomUUID(), award.getId())));

        assertThat(l1.getAwardStatus()).isEqualTo(Rfq.LINE_OPEN);
        assertThat(l1.getAwardedQuantity()).isEqualByComparingTo("5");
    }

    @Test
    void directoryProjections() {
        UUID company = UUID.randomUUID();
        projections.apply("CompanyBlocked", mapper.readTree("{\"companyId\":\"%s\"}".formatted(company)));
        verify(directory).upsertCompany(company, null, null, null, null, null, null, null, true);
        projections.apply("SellerReliabilityScored", mapper.readTree("{\"companyId\":\"%s\",\"score\":57.26}".formatted(company)));
        verify(directory).updateReliability(company, new BigDecimal("57.3"));
        UUID offer = UUID.randomUUID();
        projections.apply("OfferUpserted", mapper.readTree("""
                {"offerId":"%s","sellerCompanyId":"%s","masterProductId":"%s","status":"ACTIVE","listPriceNet":{"amount":"17.60","currency":"PLN"}}"""
                .formatted(offer, company, UUID.randomUUID())));
        // no moq in the event (older producer shape) → null: the stored MOQ is kept, an unknown one stays unchecked
        verify(directory).upsertOffer(eq(offer), eq(company), any(), any(), eq("ACTIVE"), eq(new BigDecimal("17.60")), any(), any(),
                isNull(), isNull());
        UUID withMoq = UUID.randomUUID();
        projections.apply("OfferUpserted", mapper.readTree("""
                {"offerId":"%s","sellerCompanyId":"%s","masterProductId":"%s","status":"ACTIVE","netPrice":"18.00","moq":40,"orderMultiple":20}"""
                .formatted(withMoq, company, UUID.randomUUID())));
        verify(directory).upsertOffer(eq(withMoq), eq(company), any(), any(), eq("ACTIVE"), eq(new BigDecimal("18.00")), any(), any(),
                eq(40), eq(20));
        // I5: a non-positive or non-integral multiple is treated as unknown
        assertThat(RfqProjections.orderMultiple(mapper.readTree("{\"orderMultiple\":0}"))).isNull();
        assertThat(RfqProjections.orderMultiple(mapper.readTree("{\"orderMultiple\":\"6\"}"))).isNull();
        assertThat(RfqProjections.orderMultiple(mapper.readTree("{\"orderMultiple\":6}"))).isEqualTo(6);
        // inventory sends categoryPath as an array (schema MasterProductUpserted): joined, never a DLT record
        UUID product = UUID.randomUUID();
        projections.apply("MasterProductUpserted", mapper.readTree("""
                {"masterProductId":"%s","name":"Folia","gtin":null,"categoryPath":["Opakowania","Folie"],"status":"PROVISIONAL"}"""
                .formatted(product)));
        verify(directory).upsertProduct(product, "Folia", null, "Opakowania › Folie", null, "PROVISIONAL");
    }

    @Test
    void listenerRunsEachEventOnceAndSkipsIrrelevantTypes() {
        Set<UUID> seen = new HashSet<>();
        IdempotentConsumer idem = mock(IdempotentConsumer.class);
        when(idem.runOnce(any(), anyString(), any())).thenAnswer(i -> {
            if (!seen.add(i.getArgument(0))) {
                return false;
            }
            ((Runnable) i.getArgument(2)).run();
            return true;
        });
        RfqEventListener listener = new RfqEventListener(idem, projections, mapper, "rfq");
        String event = """
                {"eventId":"%s","eventType":"OrderSubmitted","payload":{"orderId":"%s","orderNumber":"Z/1","rfqAwardId":"%s"}}"""
                .formatted(UUID.randomUUID(), UUID.randomUUID(), award.getId());
        assertThat(listener.handle(event)).isTrue();
        assertThat(listener.handle(event)).isFalse();
        assertThat(listener.handle("{\"eventId\":\"%s\",\"eventType\":\"InvoiceIssued\",\"payload\":{}}".formatted(UUID.randomUUID())))
                .isFalse();
        assertThat(listener.handle("not json")).isFalse();
        verify(store, times(1)).saveAward(award);
    }
}
