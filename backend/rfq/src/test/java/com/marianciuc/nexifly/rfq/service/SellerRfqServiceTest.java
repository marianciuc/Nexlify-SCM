package com.marianciuc.nexifly.rfq.service;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.rfq.domain.Bid;
import com.marianciuc.nexifly.rfq.domain.Counter;
import com.marianciuc.nexifly.rfq.domain.Directory.Company;
import com.marianciuc.nexifly.rfq.domain.Rfq;
import com.marianciuc.nexifly.rfq.store.DirectoryStore;
import com.marianciuc.nexifly.rfq.store.RfqStore;
import com.marianciuc.nexifly.rfq.web.Dto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static com.marianciuc.nexifly.rfq.service.BuyerRfqServiceTest.assertCode;
import static com.marianciuc.nexifly.rfq.service.RfqFixtures.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Visibility (I1, I9), bid rules (I5), counter answers (§4.4). */
class SellerRfqServiceTest {

    RfqStore store = mock(RfqStore.class);
    DirectoryStore directory = mock(DirectoryStore.class);
    RfqEvents events = mock(RfqEvents.class);
    SellerRfqService service;
    Rfq rfq;

    @BeforeEach
    void setUp() {
        service = new SellerRfqService(store, directory, new RfqViews(store, directory), events,
                Clock.fixed(NOW, ZoneOffset.UTC));
        rfq = closedRfq(true);
        rfq.setStatus(Rfq.PUBLISHED);
        rfq.setDeadline(NOW.plus(Duration.ofDays(2)));
        rfq.setCategory("Opakowania");
        when(store.findRfqForUpdate(rfq.getId())).thenReturn(Optional.of(rfq));
        when(store.findRfq(rfq.getId())).thenReturn(Optional.of(rfq));
        when(directory.companyOrUnknown(any())).thenAnswer(i -> i.getArgument(0).equals(A) ? seller(A, "Agro-Pol", false)
                : Company.unknown(i.getArgument(0)));
        when(directory.sellerCategories(any())).thenReturn(List.of());
        when(directory.offersOfSeller(any())).thenReturn(List.of());
        when(directory.products(any())).thenReturn(Map.of());
        when(store.bidsOfSeller(any())).thenReturn(List.of());
        when(store.findBid(rfq.getId(), A)).thenReturn(Optional.empty());
    }

    CurrentUser sellerUser() {
        return new CurrentUser(UUID.randomUUID(), A, Set.of("SALES_MANAGER"), Set.of("SELL"));
    }

    @Test
    void visibilityByScopeInvitationAndCategory() {
        Set<String> cats = Set.of("opakowania");
        assertThat(RfqViews.visibleToSeller(rfq, A, cats, false)).isTrue();          // CATEGORIES, matching
        assertThat(RfqViews.visibleToSeller(rfq, A, Set.of("bhp"), false)).isFalse();
        rfq.setScope("INVITED");
        assertThat(RfqViews.visibleToSeller(rfq, A, cats, false)).isFalse();
        rfq.getInvitedSellerIds().add(A.toString());
        assertThat(RfqViews.visibleToSeller(rfq, A, cats, false)).isTrue();
        assertThat(RfqViews.visibleToSeller(rfq, BUYER, cats, false)).isFalse();     // own tender
        rfq.setStatus(Rfq.DRAFT);
        assertThat(RfqViews.visibleToSeller(rfq, A, cats, true)).isFalse();
    }

    @Test
    void targetPriceOnlyWhenVisible() {
        Dto.SellerRfq hidden = service.get(rfq, A);
        assertThat(hidden.lines()).allSatisfy(l -> assertThat(l.targetPrice()).isNull());
        rfq.setTargetPriceVisible(true);
        assertThat(service.get(rfq, A).lines().getFirst().targetPrice()).isEqualTo("17.50");
    }

    Dto.SaveBidPayload payload(boolean submit, Dto.BidLinePayload... lines) {
        return new Dto.SaveBidPayload(rfq.getId().toString(), List.of(lines), null, "wh", "", submit);
    }

    @Test
    void submitBidComputesDeliveryValidityAndPublishes() {
        Dto.SellerBid bid = service.saveBid(sellerUser(), rfq.getId(), payload(true,
                new Dto.BidLinePayload("L1", UUID.randomUUID().toString(), "17,20", BigDecimal.valueOf(400), 2, false, null),
                new Dto.BidLinePayload("L2", null, "0", BigDecimal.ZERO, 0, true, null)));
        assertThat(bid.status()).isEqualTo("SUBMITTED");
        assertThat(bid.lines().getFirst().unitPrice()).isEqualTo("17.20");
        assertThat(bid.validUntil()).isEqualTo(rfq.getDeadline().plus(Duration.ofDays(7)));
        assertThat(bid.delivery().total()).isNotEqualTo("0.00");
        verify(events).bidSubmitted(eq(rfq), any(), eq(688_000L));
    }

    @Test
    void submittedBidIsQuotedByLogisticButADraftKeepsTheEstimate() {
        DeliveryQuotes quotes = mock(DeliveryQuotes.class);
        Bid.Delivery logistic = new Bid.Delivery(1, 371, "412.37", 0, "0.00", "8:00–12:00", "0.00", "412.37",
                "247.42", Map.of("L1", "164.95"), false, "q-91", "GRAPHHOPPER");
        when(quotes.quote(any())).thenReturn(logistic);
        rfq.setDeliveryLocationId("loc-tender");
        service = new SellerRfqService(store, directory, new RfqViews(store, directory), events,
                Clock.fixed(NOW, ZoneOffset.UTC), quotes);
        String offer = UUID.randomUUID().toString();

        Dto.SellerBid draft = service.saveBid(sellerUser(), rfq.getId(), payload(false,
                new Dto.BidLinePayload("L1", offer, "17.20", BigDecimal.valueOf(400), 2, false, null)));
        assertThat(draft.delivery().estimated()).isTrue();
        org.mockito.Mockito.verifyNoInteractions(quotes);

        Dto.SellerBid bid = service.saveBid(sellerUser(), rfq.getId(), payload(true,
                new Dto.BidLinePayload("L1", offer, "17.20", BigDecimal.valueOf(400), 2, false, null)));
        assertThat(bid.delivery().estimated()).isFalse();
        assertThat(bid.delivery().quoteId()).isEqualTo("q-91");
        assertThat(bid.delivery().total()).isEqualTo("412.37");
        var captor = org.mockito.ArgumentCaptor.forClass(DeliveryQuotes.Request.class);
        verify(quotes).quote(captor.capture());
        DeliveryQuotes.Request r = captor.getValue();
        assertThat(r.seller().id()).isEqualTo(A);
        assertThat(r.warehouseId()).isEqualTo("wh");
        assertThat(r.locationId()).isEqualTo("loc-tender");
        assertThat(r.lines()).singleElement().satisfies(l -> {
            assertThat(l.offerId()).isEqualTo(offer);
            assertThat(l.value()).isEqualTo(688_000L);
        });
    }

    @Test
    void bidRules() {
        assertCode(() -> service.saveBid(sellerUser(), rfq.getId(), payload(true,
                new Dto.BidLinePayload("L1", "x", "17.20", BigDecimal.valueOf(500), 2, false, null))), "BID_OFFER_INVALID");
        rfq.setPartialQuantities(false);
        assertCode(() -> service.saveBid(sellerUser(), rfq.getId(), payload(true,
                new Dto.BidLinePayload("L1", "x", "17.20", BigDecimal.valueOf(300), 2, false, null))), "PARTIAL_QTY_NOT_ALLOWED");
        rfq.setSubstitutesAllowed(false);
        assertCode(() -> service.saveBid(sellerUser(), rfq.getId(), payload(true,
                new Dto.BidLinePayload("L1", "x", "17.20", BigDecimal.valueOf(400), 2, false,
                        new Bid.Substitute("y", "Folia 20", "FS-20", "cheaper", "16.00")))), "ALTERNATIVE_NOT_ALLOWED");
        rfq.setDeadline(NOW.minusSeconds(1));
        assertCode(() -> service.saveBid(sellerUser(), rfq.getId(), payload(false)), "RFQ_NOT_OPEN");
    }

    @Test
    void counterAnswerRangeMarginAndRevision() {
        rfq.setStatus(Rfq.NEGOTIATING);
        Bid bid = bid(rfq, A, Bid.COUNTERED, "L1", "17.40", 250);
        Counter c = new Counter();
        c.setId(UUID.randomUUID());
        c.setRfqId(rfq.getId());
        c.setBidId(bid.getId());
        c.setSellerCompanyId(A);
        c.setCreatedAt(NOW);
        c.setDueAt(NOW.plus(Duration.ofHours(48)));
        c.setLines(new ArrayList<>(List.of(new Counter.Line("L1", "Folia", "17.40", "16.90", BigDecimal.valueOf(250), "16.500"))));
        when(store.findCounter(c.getId())).thenReturn(Optional.of(c));
        when(store.findCounterForUpdate(c.getId())).thenReturn(Optional.of(c));
        when(store.findBid(bid.getId())).thenReturn(Optional.of(bid));

        assertCode(() -> service.answerCounter(A, c.getId(), new Dto.AnswerCounterPayload(c.getId().toString(),
                List.of(new Dto.CounterLineAnswer("L1", "NEW_PRICE", "17.50")), "")), "COUNTER_ANSWER_OUT_OF_RANGE");
        // 16,90 with unit cost 16,50 → margin 2,4 % < 5 %
        assertCode(() -> service.answerCounter(A, c.getId(), new Dto.AnswerCounterPayload(c.getId().toString(),
                List.of(new Dto.CounterLineAnswer("L1", "ACCEPT", null)), "")), "MARGIN_BELOW_MIN");

        service.answerCounter(A, c.getId(), new Dto.AnswerCounterPayload(c.getId().toString(),
                List.of(new Dto.CounterLineAnswer("L1", "NEW_PRICE", "17.40")), "ok"));
        assertThat(c.getStatus()).isEqualTo(Counter.ANSWERED);
        assertThat(bid.getStatus()).isEqualTo(Bid.SUBMITTED);
        assertThat(rfq.getStatus()).isEqualTo(Rfq.CLOSED);
        verify(events).counterAnswered(eq(rfq), eq(c), eq("REVISED"), eq(1));

        c.setStatus(Counter.OPEN);
        c.setDueAt(NOW.minusSeconds(1));
        assertCode(() -> service.answerCounter(A, c.getId(), new Dto.AnswerCounterPayload(c.getId().toString(),
                List.of(), "")), "COUNTER_EXPIRED");
    }

    @Test
    void marginPct() {
        assertThat(SellerRfqService.marginPct("17.00", "14.800")).isEqualTo(12.9);
    }
}
