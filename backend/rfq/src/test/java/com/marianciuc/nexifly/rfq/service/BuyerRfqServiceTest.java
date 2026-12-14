package com.marianciuc.nexifly.rfq.service;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.rfq.domain.Award;
import com.marianciuc.nexifly.rfq.domain.Bid;
import com.marianciuc.nexifly.rfq.domain.Directory.Company;
import com.marianciuc.nexifly.rfq.domain.Rfq;
import com.marianciuc.nexifly.rfq.store.DirectoryStore;
import com.marianciuc.nexifly.rfq.store.RfqStore;
import com.marianciuc.nexifly.rfq.web.Dto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static com.marianciuc.nexifly.rfq.service.RfqFixtures.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Award (I11, note 23 §6), counter-offer round (I10), evaluation weights — T-RFQ-*. */
class BuyerRfqServiceTest {

    RfqStore store = mock(RfqStore.class);
    DirectoryStore directory = mock(DirectoryStore.class);
    RfqEvents events = mock(RfqEvents.class);
    BuyerLocations locations = mock(BuyerLocations.class);
    static final String DEFAULT_LOCATION = "20000000-0000-0000-0000-000000000011";
    List<Award> saved = new ArrayList<>();
    BuyerRfqService service;
    Rfq rfq;
    Bid bidA;
    Bid bidB;

    @BeforeEach
    void setUp() {
        service = new BuyerRfqService(store, directory, new RfqViews(store, directory), events,
                Clock.fixed(NOW, ZoneOffset.UTC), JsonMapper.builder().build(), locations);
        rfq = closedRfq(true);
        bidA = bid(rfq, A, Bid.SUBMITTED, "L1", "17.20", 400, "L2", "12.50", 100, "L3", "149.00", 30);
        bidB = bid(rfq, B, Bid.SUBMITTED, "L1", "16.60", 400, "L2", "11.40", 100);
        when(store.findRfqForUpdate(rfq.getId())).thenReturn(Optional.of(rfq));
        when(store.findRfq(rfq.getId())).thenReturn(Optional.of(rfq));
        when(store.bidsOfRfq(rfq.getId())).thenReturn(List.of(bidA, bidB));
        when(store.awardsOfRfq(rfq.getId())).thenAnswer(i -> saved);
        org.mockito.Mockito.doAnswer(i -> saved.add(i.getArgument(0))).when(store).saveAward(any());
        when(directory.companies(any())).thenReturn(Map.of(A, seller(A, "Agro-Pol", false), B, seller(B, "Mega-Trade", false)));
        when(directory.companyOrUnknown(any())).thenAnswer(i -> Company.unknown(i.getArgument(0)));
        when(directory.offers(any())).thenReturn(Map.of());
        when(directory.products(any())).thenReturn(Map.of());
        when(locations.defaultLocationId(BUYER)).thenReturn(Optional.of(DEFAULT_LOCATION));
    }

    @Test
    void awardCarriesTheRealGtinAndTheBuyersDefaultLocation() {
        rfq.line("L1").setGtin("5901234000017");
        rfq.setDeliveryLocationId("loc-main"); // legacy placeholder of an old draft
        service.award(buyerUser(), rfq.getId(), payload("PerItem",
                plan("L1", A, 400, null), plan("L3", A, 30, UUID.randomUUID().toString())));

        assertThat(rfq.getDeliveryLocationId()).isEqualTo(DEFAULT_LOCATION);
        Award toA = saved.getFirst();
        // catalog line → master product GTIN; free-text line mapped to an unknown product → null (never the SKU)
        assertThat(toA.getLines()).extracting(Award.Line::rfqLineId, Award.Line::gtin)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("L1", "5901234000017"),
                        org.assertj.core.groups.Tuple.tuple("L3", null));
    }

    @Test
    void defaultLocationFromUsersElseProjectionElseDomainError() {
        assertThat(service.defaultLocation(BUYER)).isEqualTo(DEFAULT_LOCATION);

        when(locations.defaultLocationId(BUYER)).thenReturn(Optional.empty());
        Company projected = new Company(BUYER, "Bałtyk", "Bałtyk", "Gdańsk", null, true, false, true, false, null,
                null, null, null, true, List.of(), "20000000-0000-0000-0000-000000000012", "Gdynia", "ul. Hutnicza 40",
                "Gdynia");
        when(directory.companyOrUnknown(BUYER)).thenReturn(projected);
        assertThat(service.defaultLocation(BUYER)).isEqualTo("20000000-0000-0000-0000-000000000012");

        when(directory.companyOrUnknown(BUYER)).thenReturn(Company.unknown(BUYER));
        assertCode(() -> service.defaultLocation(BUYER), "RFQ_DELIVERY_LOCATION_MISSING");
        assertCode(() -> service.award(buyerUser(), rfq.getId(), payload("PerItem", plan("L1", A, 400, null))),
                "RFQ_DELIVERY_LOCATION_MISSING");
        verify(events, never()).awarded(any(), any(), anyString(), any());
    }

    Dto.AwardRfqPayload payload(String mode, Rfq.PlanLine... plan) {
        return new Dto.AwardRfqPayload(rfq.getId().toString(), List.of(plan), mode);
    }

    @Test
    void perLineAwardCreatesOneAwardAndOneRfqAwardedPerSeller() {
        Dto.AwardRfqResult result = service.award(buyerUser(), rfq.getId(), payload("PerItem",
                plan("L1", A, 400, null), plan("L2", B, 100, null), plan("L3", A, 30, UUID.randomUUID().toString())));

        assertThat(saved).hasSize(2);
        verify(events, times(2)).awarded(eq(rfq), any(Award.class), eq("PerItem"), any());
        // both bidders won something → nobody is a loser; the last award carries the (empty) list
        verify(events, times(2)).awarded(eq(rfq), any(Award.class), eq("PerItem"), eq(List.of()));
        Award toA = saved.stream().filter(a -> a.getSellerCompanyId().equals(A)).findFirst().orElseThrow();
        assertThat(toA.getLines()).extracting(Award.Line::rfqLineId).containsExactly("L1", "L3");
        assertThat(toA.getGoodsNet()).isEqualTo("11350.00");  // 400 × 17,20 + 30 × 149,00
        assertThat(toA.getStatus()).isEqualTo(Award.PENDING_ORDER);
        assertThat(rfq.getStatus()).isEqualTo(Rfq.AWARDED);
        assertThat(bidA.getStatus()).isEqualTo(Bid.PARTIALLY_ACCEPTED);
        assertThat(bidB.getStatus()).isEqualTo(Bid.PARTIALLY_ACCEPTED);
        assertThat(result.orders()).hasSize(2).allSatisfy(o -> assertThat(o.status()).isEqualTo("SUBMITTED"));
        assertThat(result.rfq().award().targetNet()).isEqualTo("12700.00");
        assertThat(result.rfq().award().bestWholeSeller()).isEqualTo("Agro-Pol");
    }

    /** Flow 43 §3 (E2E-02b): L1 split by quantity A 250 + B 150 → two awards, line AWARDED 400, B partially. */
    @Test
    void quantitySplitOfOneLineGivesTwoAwardsAndAwardedLines() {
        bidA = bid(rfq, A, Bid.SUBMITTED, "L1", "17.20", 250, "L2", "12.50", 100, "L3", "149.00", 30);
        when(store.bidsOfRfq(rfq.getId())).thenReturn(List.of(bidA, bidB));
        assertThat(rfq.getLines()).allSatisfy(l -> assertThat(l.getAwardStatus()).isEqualTo(Rfq.LINE_OPEN));

        Dto.AwardRfqResult result = service.award(buyerUser(), rfq.getId(), payload("PerItem",
                plan("L1", A, 250, null), plan("L1", B, 150, null), plan("L2", A, 100, null),
                plan("L3", A, 30, UUID.randomUUID().toString())));

        assertThat(saved).hasSize(2);
        assertThat(result.orders()).hasSize(2);
        verify(events, times(2)).awarded(eq(rfq), any(Award.class), eq("PerItem"), any());
        Award toB = saved.stream().filter(a -> a.getSellerCompanyId().equals(B)).findFirst().orElseThrow();
        assertThat(toB.getLines()).extracting(Award.Line::rfqLineId, l -> l.quantity().intValue())
                .containsExactly(org.assertj.core.groups.Tuple.tuple("L1", 150));
        assertThat(toB.getGoodsNet()).isEqualTo("2490.00"); // 150 × 16,60
        assertThat(rfq.getLines()).extracting(Rfq.RfqLine::getId, Rfq.RfqLine::getAwardStatus, l -> l.getAwardedQuantity().intValue())
                .containsExactly(org.assertj.core.groups.Tuple.tuple("L1", Rfq.LINE_AWARDED, 400),
                        org.assertj.core.groups.Tuple.tuple("L2", Rfq.LINE_AWARDED, 100),
                        org.assertj.core.groups.Tuple.tuple("L3", Rfq.LINE_AWARDED, 30));
        assertThat(bidA.getStatus()).isEqualTo(Bid.ACCEPTED);
        assertThat(bidB.getStatus()).isEqualTo(Bid.PARTIALLY_ACCEPTED); // offered L1 + L2, won part of L1
    }

    @Test
    void lineStatusesOfAPartialAward() {
        service.award(buyerUser(), rfq.getId(), payload("PerItem", plan("L1", A, 300, null), plan("L2", B, 100, null)));
        assertThat(rfq.getLines()).extracting(Rfq.RfqLine::getAwardStatus)
                .containsExactly(Rfq.LINE_PARTIALLY_AWARDED, Rfq.LINE_AWARDED, Rfq.LINE_NOT_AWARDED);
    }

    /** I11 under a split: re-awarding the lines of a failed leg counts the quantity the other leg still holds. */
    @Test
    void reAwardAfterAFailedSplitLegKeepsTheLineTotalWithinItsQuantity() {
        service.award(buyerUser(), rfq.getId(), payload("PerItem",
                plan("L1", A, 250, null), plan("L1", B, 150, null), plan("L2", A, 100, null),
                plan("L3", A, 30, UUID.randomUUID().toString())));
        Award toA = saved.stream().filter(a -> a.getSellerCompanyId().equals(A)).findFirst().orElseThrow();
        toA.setStatus(Award.FAILED); // OrderCancelled{OUT_OF_STOCK} → RfqProjections.reopenLines
        rfq.getAward().getFailedLineIds().addAll(List.of("L1", "L2", "L3"));
        rfq.refreshLineAwards(saved);
        assertThat(rfq.line("L1").getAwardStatus()).isEqualTo(Rfq.LINE_OPEN);
        assertThat(rfq.line("L1").getAwardedQuantity().intValue()).isEqualTo(150);

        assertCode(() -> service.award(buyerUser(), rfq.getId(), payload("PerItem", plan("L1", B, 400, null))),
                "AWARD_QTY_EXCEEDED");
        service.award(buyerUser(), rfq.getId(), payload("PerItem", plan("L1", B, 250, null), plan("L2", B, 100, null)));
        assertThat(rfq.line("L1").getAwardStatus()).isEqualTo(Rfq.LINE_AWARDED);
        assertThat(rfq.line("L1").getAwardedQuantity().intValue()).isEqualTo(400);
        assertThat(rfq.line("L3").getAwardStatus()).isEqualTo(Rfq.LINE_OPEN); // still failed, not re-awarded
        assertThat(rfq.getAward().getFailedLineIds()).containsExactly("L3");
    }

    @Test
    void wholeAwardAcceptsTheWinnerAndRejectsTheOtherBid() {
        service.award(buyerUser(), rfq.getId(), payload("Total",
                plan("L1", A, 400, null), plan("L2", A, 100, null), plan("L3", A, 30, UUID.randomUUID().toString())));
        assertThat(saved).hasSize(1);
        assertThat(bidA.getStatus()).isEqualTo(Bid.ACCEPTED);
        assertThat(bidB.getStatus()).isEqualTo(Bid.REJECTED);
        // B bid but won nothing → named on the (only, hence last) RfqAwarded
        verify(events).awarded(eq(rfq), any(Award.class), eq("Total"), eq(List.of(B)));
    }

    @Test
    void awardValidationErrors() {
        assertCode(() -> service.award(buyerUser(), rfq.getId(), payload("PerItem", plan("L3", A, 30, null))),
                "FREE_TEXT_UNMAPPED");
        assertCode(() -> service.award(buyerUser(), rfq.getId(), payload("PerItem", plan("L1", A, 401, null))),
                "AWARD_QTY_EXCEEDED");
        assertCode(() -> service.award(buyerUser(), rfq.getId(), payload("PerItem", plan("L1", A, 300, null),
                plan("L1", B, 200, null))), "AWARD_QTY_EXCEEDED");
        assertCode(() -> service.award(buyerUser(), rfq.getId(), payload("PerItem")), "AWARD_EMPTY");
        bidB.setValidUntil(NOW.minusSeconds(1));
        assertCode(() -> service.award(buyerUser(), rfq.getId(), payload("PerItem", plan("L1", B, 400, null))),
                "BID_EXPIRED");
        when(directory.companies(any())).thenReturn(Map.of(A, seller(A, "Agro-Pol", true)));
        assertCode(() -> service.award(buyerUser(), rfq.getId(), payload("PerItem", plan("L1", A, 400, null))),
                "SELLER_BLOCKED");
        verify(events, never()).awarded(any(), any(), anyString(), any());
    }

    @Test
    void splitNotAllowedWithoutPerLineAward() {
        rfq.setAwardPerLine(false);
        assertCode(() -> service.award(buyerUser(), rfq.getId(), payload("PerItem", plan("L1", A, 400, null),
                plan("L2", B, 100, null))), "SPLIT_NOT_ALLOWED");
    }

    @Test
    void awardBeforeDeadlineOnlyWithEarlyAward() {
        rfq.setStatus(Rfq.PUBLISHED);
        assertCode(() -> service.award(buyerUser(), rfq.getId(), payload("Total", plan("L1", A, 400, null))),
                "RFQ_INVALID_TRANSITION");
    }

    @Test
    void foreignTenderIsNotFound() {
        assertCode(() -> service.award(new com.marianciuc.nexifly.commons.context.CurrentUser(UUID.randomUUID(), B,
                java.util.Set.of("PURCHASER"), java.util.Set.of("BUY")), rfq.getId(), payload("Total")), "NOT_FOUND");
    }

    @Test
    void singleCounterRound() {
        when(store.findBid(rfq.getId(), A)).thenReturn(Optional.of(bidA));
        service.sendCounter(BUYER, rfq.getId(), new Dto.SendCounterPayload(rfq.getId().toString(), A.toString(),
                List.of(new Dto.CounterLinePrice("L2", "12.00")), "", 48));
        assertThat(rfq.getStatus()).isEqualTo(Rfq.NEGOTIATING);
        assertThat(bidA.getStatus()).isEqualTo(Bid.COUNTERED);
        verify(events).counterSent(eq(rfq), any());
        rfq.setStatus(Rfq.CLOSED);
        assertCode(() -> service.sendCounter(BUYER, rfq.getId(), new Dto.SendCounterPayload(rfq.getId().toString(),
                A.toString(), List.of(new Dto.CounterLinePrice("L1", "17.00")), "", 48)), "COUNTER_ROUND_USED");
    }

    @Test
    void counterPriceMustBeBelowTheOffer() {
        when(store.findBid(rfq.getId(), A)).thenReturn(Optional.of(bidA));
        assertCode(() -> service.sendCounter(BUYER, rfq.getId(), new Dto.SendCounterPayload(rfq.getId().toString(),
                A.toString(), List.of(new Dto.CounterLinePrice("L2", "12.50")), "", 48)), "COUNTER_PRICE_INVALID");
    }

    @Test
    void weightsMustSumToOne() {
        var patch = JsonMapper.builder().build().readTree("{\"weights\":{\"price\":0.7,\"leadTime\":0.15,\"completeness\":0.15,\"reliability\":0.1}}");
        assertCode(() -> service.patchEvaluation(BUYER, rfq.getId(), patch), "RFQ_WEIGHTS_SUM_INVALID");
    }

    static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String code) {
        assertThatThrownBy(call).isInstanceOf(DomainException.class).extracting("code").isEqualTo(code);
    }
}
