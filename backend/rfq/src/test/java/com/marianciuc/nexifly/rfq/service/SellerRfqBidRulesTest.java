package com.marianciuc.nexifly.rfq.service;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.rfq.domain.Award;
import com.marianciuc.nexifly.rfq.domain.Bid;
import com.marianciuc.nexifly.rfq.domain.Counter;
import com.marianciuc.nexifly.rfq.domain.Directory.Company;
import com.marianciuc.nexifly.rfq.domain.Directory.Offer;
import com.marianciuc.nexifly.rfq.domain.Directory.Product;
import com.marianciuc.nexifly.rfq.domain.Rfq;
import com.marianciuc.nexifly.rfq.store.DirectoryStore;
import com.marianciuc.nexifly.rfq.store.RfqStore;
import com.marianciuc.nexifly.rfq.web.Dto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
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
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Seller side (note 23 §5, SCR-217…221): board visibility and ordering (T-RFQ-10), Q&A, bid-line validation
 * (T-RFQ-02 foreign / wrong-product offer, substitute without reason; T-RFQ-06 partial qty), validity, withdrawal
 * and the counter-offer answer (T-RFQ-08 one round, REVISED out of range → 422).
 */
class SellerRfqBidRulesTest {

    static final UUID P1 = UUID.fromString("10000000-0000-0000-0000-000000000001");
    static final UUID OFFER = UUID.fromString("30000000-0000-0000-0000-000000000001");

    RfqStore store = mock(RfqStore.class);
    DirectoryStore directory = mock(DirectoryStore.class);
    RfqEvents events = mock(RfqEvents.class);
    SellerRfqService service;
    Rfq rfq;
    Company me = seller(A, "Agro-Pol", false);
    List<Offer> myOffers = new ArrayList<>();

    @BeforeEach
    void setUp() {
        service = new SellerRfqService(store, directory, new RfqViews(store, directory), events,
                Clock.fixed(NOW, ZoneOffset.UTC));
        rfq = closedRfq(true);
        rfq.setStatus(Rfq.PUBLISHED);
        rfq.setDeadline(NOW.plus(Duration.ofDays(2)));
        rfq.setCategory("Opakowania");
        rfq.line("L1").setMasterProductId(P1.toString());
        when(store.findRfqForUpdate(rfq.getId())).thenReturn(Optional.of(rfq));
        when(store.findRfq(rfq.getId())).thenReturn(Optional.of(rfq));
        when(directory.companyOrUnknown(any())).thenAnswer(i -> i.getArgument(0).equals(A) ? me
                : Company.unknown(i.getArgument(0)));
        when(directory.offersOfSeller(A)).thenAnswer(i -> myOffers);
        when(directory.products(any())).thenReturn(Map.of(P1, new Product(P1, "Folia stretch", "5901234000017",
                "Opakowania", "szt.", "ACTIVE")));
        when(store.findBid(rfq.getId(), A)).thenReturn(Optional.empty());
    }

    static CurrentUser user(String... caps) {
        return new CurrentUser(UUID.randomUUID(), A, Set.of("SALES_MANAGER"), Set.of(caps));
    }

    static Dto.BidLinePayload line(String rfqLineId, String offerId, String price, int qty, Bid.Substitute sub) {
        return new Dto.BidLinePayload(rfqLineId, offerId, price, BigDecimal.valueOf(qty), -3, null, sub);
    }

    Dto.SaveBidPayload submit(Dto.BidLinePayload... lines) {
        return new Dto.SaveBidPayload(rfq.getId().toString(), List.of(lines), null, null, null, true);
    }

    Offer offer(UUID id, UUID product, String status) {
        Offer o = new Offer(id, A, product, "SKU-" + id.toString().substring(0, 4), status, new BigDecimal("17.20"),
                new BigDecimal("14.00"), 2, null);
        myOffers.add(o);
        return o;
    }

    // ================================================================== board

    @Nested
    class Board {

        Rfq tender(String scope, Duration deadlineIn, String status) {
            Rfq r = closedRfq(true);
            r.setStatus(status);
            r.setScope(scope);
            r.setCategory("Opakowania");
            r.setDeadline(NOW.plus(deadlineIn));
            return r;
        }

        @Test
        void T_RFQ_10_invitationsFirstThenNearestDeadlineOnlyOpenAndVisibleTenders() {
            Rfq later = tender("CATEGORIES", Duration.ofDays(5), Rfq.PUBLISHED);
            Rfq sooner = tender("CATEGORIES", Duration.ofDays(1), Rfq.PUBLISHED);
            Rfq invited = tender("INVITED", Duration.ofDays(9), Rfq.PUBLISHED);
            invited.getInvitedSellerIds().add(A.toString());
            Rfq publicOther = tender("PUBLIC", Duration.ofDays(3), Rfq.PUBLISHED);
            publicOther.setCategory("BHP");
            publicOther.getLines().forEach(l -> l.setCategory("BHP"));
            Rfq foreignCategory = tender("CATEGORIES", Duration.ofDays(1), Rfq.PUBLISHED);
            foreignCategory.setCategory("BHP");
            Rfq past = tender("PUBLIC", Duration.ofSeconds(-1), Rfq.PUBLISHED);
            Rfq noDeadline = tender("PUBLIC", Duration.ZERO, Rfq.PUBLISHED);
            noDeadline.setDeadline(null);
            Rfq closed = tender("PUBLIC", Duration.ofDays(1), Rfq.CLOSED);
            when(store.publicRfqs()).thenReturn(List.of(later, sooner, invited, publicOther, foreignCategory, past,
                    noDeadline, closed));

            List<Dto.SellerRfq> board = service.board(A);

            assertThat(board).extracting(Dto.SellerRfq::id).containsExactly(invited.getId().toString(),
                    sooner.getId().toString(), publicOther.getId().toString(), later.getId().toString());
            assertThat(board).extracting(Dto.SellerRfq::scope)
                    .containsExactly("INVITATION", "CATEGORY", "PUBLIC", "CATEGORY");
        }

        @Test
        void allIncludesClosedTendersIBidOn() {
            Rfq closed = tender("INVITED", Duration.ofDays(-1), Rfq.CLOSED);
            Bid mine = bid(closed, A, Bid.SUBMITTED, "L1", "17.00", 400);
            when(store.bidsOfSeller(A)).thenReturn(List.of(mine));
            Rfq hidden = tender("INVITED", Duration.ofDays(1), Rfq.PUBLISHED);
            when(store.publicRfqs()).thenReturn(List.of(closed, hidden));

            assertThat(service.all(A)).extracting(Dto.SellerRfq::id).containsExactly(closed.getId().toString());
            assertCode(() -> service.get(hidden, A), "NOT_FOUND");
        }

        @Test
        void summaryWinRateAndWonValue() {
            Bid accepted = bid(rfq, A, Bid.ACCEPTED, "L1", "1.00", 1);
            Bid partial = bid(rfq, A, Bid.PARTIALLY_ACCEPTED, "L1", "1.00", 1);
            Bid rejected = bid(rfq, A, Bid.REJECTED, "L1", "1.00", 1);
            Bid old = bid(rfq, A, Bid.SUBMITTED, "L1", "1.00", 1);
            old.setSubmittedAt(NOW.minus(Duration.ofDays(31)));
            Bid draft = bid(rfq, A, Bid.DRAFT, "L1", "1.00", 1);
            Bid unsent = bid(rfq, A, Bid.WITHDRAWN, "L1", "1.00", 1);
            unsent.setSubmittedAt(null);
            when(store.bidsOfSeller(A)).thenReturn(List.of(accepted, partial, rejected, old, draft, unsent));
            Award won = new Award();
            won.setGoodsNet("1000.50");
            won.getLines().add(new Award.Line("L1", null, null, null, "x", null, "szt.", BigDecimal.ONE, "1", "1", null));
            won.getLines().add(new Award.Line("L2", null, null, null, "x", null, "szt.", BigDecimal.ONE, "1", "1", null));
            Award failed = new Award();
            failed.setStatus(Award.FAILED);
            failed.setGoodsNet("99.00");
            when(store.awardsOfSeller(A)).thenReturn(List.of(won, failed));

            assertThat(service.summary(A)).isEqualTo(new Dto.SellerRfqBoardSummary(3, 66.7, 2, "1000.50"));
            when(store.bidsOfSeller(A)).thenReturn(List.of());
            when(store.awardsOfSeller(A)).thenReturn(List.of());
            assertThat(service.summary(A)).isEqualTo(new Dto.SellerRfqBoardSummary(0, 0, 0, "0.00"));
        }
    }

    // ================================================================== Q&A

    @Test
    void questionsOnlyWhileOpenNonEmptyAndOnAKnownLine() {
        assertCode(() -> service.askQuestion(A, rfq.getId(), " ", null), "VALIDATION_ERROR");
        assertCode(() -> service.askQuestion(A, rfq.getId(), null, null), "VALIDATION_ERROR");
        assertCode(() -> service.askQuestion(A, rfq.getId(), "Kolor?", "L9"), "VALIDATION_ERROR");
        assertCode(() -> service.askQuestion(A, UUID.randomUUID(), "Kolor?", null), "NOT_FOUND");
        assertCode(() -> service.askQuestion(BUYER, rfq.getId(), "Kolor?", null), "NOT_FOUND"); // own tender

        service.askQuestion(A, rfq.getId(), "  Kolor folii? ", "L1");
        Rfq.Question q = rfq.getQuestions().getFirst();
        assertThat(q.getText()).isEqualTo("Kolor folii?");
        assertThat(q.getLineId()).isEqualTo("L1");
        assertThat(q.getAuthor()).isEqualTo("Agro-Pol");
        assertThat(q.getAuthorCompanyId()).isEqualTo(A);
        // the author sees its own name, another seller does not
        assertThat(service.get(rfq, A).questions().getFirst().author()).isEqualTo("Agro-Pol");
        rfq.setScope("PUBLIC");
        assertThat(service.get(rfq, B).questions().getFirst().author()).isEmpty();

        rfq.setStatus(Rfq.CLOSED);
        when(store.bidsOfSeller(A)).thenReturn(List.of(bid(rfq, A, Bid.SUBMITTED, "L1", "1.00", 1)));
        assertCode(() -> service.askQuestion(A, rfq.getId(), "Kolor?", null), "RFQ_NOT_OPEN");
    }

    // ================================================================== bids

    @Nested
    class SaveBid {

        @Test
        void submittedBidMapsTheOfferToItsMasterProductAndPublishesBidSubmitted() {
            offer(OFFER, P1, "ACTIVE");
            Dto.SellerBid bid = service.saveBid(user("SELL"), rfq.getId(), new Dto.SaveBidPayload(null,
                    List.of(line("L1", OFFER.toString(), "17.20", 400, null)), NOW.plus(Duration.ofDays(9)),
                    "WH-1", "  szybko ", true));

            ArgumentCaptor<Bid> saved = ArgumentCaptor.forClass(Bid.class);
            verify(store).saveBid(saved.capture());
            Bid b = saved.getValue();
            assertThat(b.getRevision()).isEqualTo(1);
            assertThat(b.getNotes()).isEqualTo("szybko");
            assertThat(b.getValidUntil()).isEqualTo(NOW.plus(Duration.ofDays(9)));
            Bid.Line l = b.getLines().getFirst();
            assertThat(l.getProductId()).isEqualTo(P1.toString());
            assertThat(l.getProductName()).isEqualTo("Folia stretch");
            assertThat(l.getName()).isEqualTo("Folia stretch");
            assertThat(l.getLeadTimeDays()).isZero(); // negative lead time clamped
            assertThat(bid.total()).isNotEqualTo("0.00");
            verify(store).saveBidRevision(b);
            verify(events).bidSubmitted(eq(rfq), eq(b), eq(688_000L));
        }

        @Test
        void draftSaveSkipsValidationAndKeepsTheBidADraft() {
            Dto.SellerBid bid = service.saveBid(user(), rfq.getId(), new Dto.SaveBidPayload(null,
                    List.of(line("L1", null, "abc", 999, null),
                            new Dto.BidLinePayload("L2", null, null, null, null, true, null)), null, null, null, false));

            assertThat(bid.status()).isEqualTo(Bid.DRAFT);
            assertThat(bid.validUntil()).isNull();
            assertThat(bid.lines().getFirst().unitPrice()).isEqualTo("0.00");
            assertThat(bid.lines().get(1).skipped()).isTrue();
            assertThat(bid.lines().get(1).quantity()).isZero();
            verify(store, never()).saveBidRevision(any());
            verify(events, never()).bidSubmitted(any(), any(), anyLong());
        }

        @Test
        void withdrawnBidCanBeResavedAsDraftAndASubmittedOneRevised() {
            Bid existing = bid(rfq, A, Bid.WITHDRAWN, "L1", "17.00", 400);
            existing.setRevision(1);
            when(store.findBid(rfq.getId(), A)).thenReturn(Optional.of(existing));
            service.saveBid(user("SELL"), rfq.getId(), new Dto.SaveBidPayload(null, List.of(), null, null, null, null));
            assertThat(existing.getStatus()).isEqualTo(Bid.DRAFT);

            existing.setStatus(Bid.SUBMITTED);
            service.saveBid(user("SELL"), rfq.getId(), new Dto.SaveBidPayload(null, null, null, null, null, false));
            assertThat(existing.getStatus()).isEqualTo(Bid.SUBMITTED); // a draft save does not un-submit

            service.saveBid(user("SELL"), rfq.getId(), submit(line("L1", OFFER.toString(), "17.00", 400, null)));
            assertThat(existing.getRevision()).isEqualTo(2);
            assertThat(existing.getId()).isNotNull();
        }

        @Test
        void tenderMustBeVisibleAndOpen() {
            assertCode(() -> service.saveBid(user("SELL"), UUID.randomUUID(), submit()), "NOT_FOUND");
            rfq.setScope("INVITED");
            assertCode(() -> service.saveBid(user("SELL"), rfq.getId(), submit()), "NOT_FOUND");
            rfq.setScope("PUBLIC");
            rfq.setDeadline(null);
            assertCode(() -> service.saveBid(user("SELL"), rfq.getId(), submit()), "RFQ_NOT_OPEN");
            rfq.setDeadline(NOW.plus(Duration.ofDays(1)));
            rfq.setStatus(Rfq.CANCELLED);
            when(store.bidsOfSeller(A)).thenReturn(List.of(bid(rfq, A, Bid.SUBMITTED, "L1", "1.00", 1)));
            assertCode(() -> service.saveBid(user("SELL"), rfq.getId(), submit()), "RFQ_NOT_OPEN");
        }

        @Test
        void onlyAVerifiedUnblockedSellingCompanySubmits() {
            assertCode(() -> service.saveBid(user("BUY"), rfq.getId(), submit()), "COMPANY_NOT_VERIFIED");
            me = new Company(A, "Agro-Pol", "Agro-Pol", "Szczecin", "1", false, true, false, false, 90.0, null, null,
                    null, true, List.of("Opakowania"), null, null, null, null);
            assertCode(() -> service.saveBid(user("SELL"), rfq.getId(), submit()), "COMPANY_NOT_VERIFIED");
            me = seller(A, "Agro-Pol", true);
            assertCode(() -> service.saveBid(user("SELL"), rfq.getId(), submit()), "SELLER_BLOCKED");
        }

        @Test
        void decidedBidIsNotEditable() {
            for (String status : List.of(Bid.SHORTLISTED, Bid.COUNTERED, Bid.ACCEPTED, Bid.REJECTED)) {
                when(store.findBid(rfq.getId(), A)).thenReturn(Optional.of(bid(rfq, A, status, "L1", "1.00", 1)));
                assertCode(() -> service.saveBid(user("SELL"), rfq.getId(), submit()), "BID_NOT_EDITABLE");
            }
        }

        @Test
        void unknownDuplicateOrNoLines() {
            assertCode(() -> service.saveBid(user("SELL"), rfq.getId(), submit(line("L9", "x", "1.00", 1, null))),
                    "BID_OFFER_INVALID");
            assertCode(() -> service.saveBid(user("SELL"), rfq.getId(), submit(line("L1", "x", "1.00", 1, null),
                    line("L1", "x", "1.00", 1, null))), "BID_OFFER_INVALID");
            assertCode(() -> service.saveBid(user("SELL"), rfq.getId(), submit(
                    new Dto.BidLinePayload("L1", null, null, null, null, true, null))), "BID_OFFER_INVALID");
        }

        @Test
        void T_RFQ_02_offerMustBeMineActiveAndForTheRequestedProduct() {
            offer(OFFER, P1, "ACTIVE");
            UUID paused = UUID.randomUUID();
            offer(paused, P1, "PAUSED");
            UUID otherProduct = UUID.randomUUID();
            offer(otherProduct, UUID.randomUUID(), "ACTIVE");

            assertCode(() -> service.saveBid(user("SELL"), rfq.getId(), submit(line("L1", " ", "17.20", 400, null))),
                    "BID_OFFER_INVALID");
            assertCode(() -> service.saveBid(user("SELL"), rfq.getId(), submit(line("L1", UUID.randomUUID().toString(),
                    "17.20", 400, null))), "BID_OFFER_INVALID"); // foreign offer
            assertCode(() -> service.saveBid(user("SELL"), rfq.getId(), submit(line("L1", paused.toString(),
                    "17.20", 400, null))), "BID_OFFER_NOT_ACTIVE");
            assertCode(() -> service.saveBid(user("SELL"), rfq.getId(), submit(line("L1", otherProduct.toString(),
                    "17.20", 400, null))), "BID_OFFER_INVALID");
            // the same offer is fine as a declared substitute
            service.saveBid(user("SELL"), rfq.getId(), submit(line("L1", OFFER.toString(), "17.20", 400,
                    new Bid.Substitute(otherProduct.toString(), "Folia 20", "FS-20", "dostępna od ręki", "16,50"))));
            verify(events).bidSubmitted(eq(rfq), any(), eq(660_000L));
        }

        @Test
        void T_RFQ_02_substituteNeedsAReasonAndMustBeAllowed() {
            Bid.Substitute noReason = new Bid.Substitute(OFFER.toString(), "Folia 20", "FS-20", " ", null);
            assertCode(() -> service.saveBid(user("SELL"), rfq.getId(), submit(line("L1", null, "17.20", 400, noReason))),
                    "ALTERNATIVE_REASON_REQUIRED");
            Bid.Substitute nullReason = new Bid.Substitute(OFFER.toString(), "Folia 20", "FS-20", null, "1.00");
            assertCode(() -> service.saveBid(user("SELL"), rfq.getId(), submit(line("L1", null, "17.20", 400, nullReason))),
                    "ALTERNATIVE_REASON_REQUIRED");
            rfq.setSubstitutesAllowed(false);
            assertCode(() -> service.saveBid(user("SELL"), rfq.getId(), submit(line("L1", null, "17.20", 400, nullReason))),
                    "ALTERNATIVE_NOT_ALLOWED");
        }

        @Test
        void T_RFQ_06_quantityAndPriceRules() {
            assertCode(() -> service.saveBid(user("SELL"), rfq.getId(), submit(line("L1", "x", "17.20", 0, null),
                    line("L2", "x", "12.00", 100, null))), "BID_OFFER_INVALID");
            assertCode(() -> service.saveBid(user("SELL"), rfq.getId(), submit(line("L1", "x", "0", 400, null))),
                    "BID_OFFER_INVALID");
            assertCode(() -> service.saveBid(user("SELL"), rfq.getId(), submit(line("L1", "x", "17.20", 401, null))),
                    "BID_OFFER_INVALID");
            rfq.setPartialQuantities(false);
            assertCode(() -> service.saveBid(user("SELL"), rfq.getId(), submit(line("L1", "x", "17.20", 399, null))),
                    "PARTIAL_QTY_NOT_ALLOWED");
            service.saveBid(user("SELL"), rfq.getId(), submit(line("L1", "x", "17.20", 400, null)));
            verify(events).bidSubmitted(eq(rfq), any(), anyLong());
        }

        @Test
        void I5_quantityRespectsTheOfferMoqAndMultiple() {
            // L1 asks for 400; my offer: MOQ 100, sold in multiples of 50
            myOffers.add(new Offer(OFFER, A, P1, "FS-23", "ACTIVE", new BigDecimal("17.20"), new BigDecimal("14.00"),
                    2, 100, 50));
            assertCode(() -> service.saveBid(user("SELL"), rfq.getId(), submit(line("L1", OFFER.toString(), "17.20", 50,
                    null))), "OFFER_QTY_RULE"); // below the MOQ (a multiple of 50 though)
            assertCode(() -> service.saveBid(user("SELL"), rfq.getId(), submit(line("L1", OFFER.toString(), "17.20", 120,
                    null))), "OFFER_QTY_RULE"); // above the MOQ but not a multiple of 50
            assertCode(() -> service.saveBid(user("SELL"), rfq.getId(), submit(line("L1", OFFER.toString(), "17.20", 450,
                    null))), "BID_OFFER_INVALID"); // a multiple, but more than requested (qtyOffered ≤ qty first)
            // a draft is not validated (autosave while the seller is still typing)
            service.saveBid(user("SELL"), rfq.getId(), new Dto.SaveBidPayload(null,
                    List.of(line("L1", OFFER.toString(), "17.20", 120, null)), null, null, null, false));
            verify(events, never()).bidSubmitted(any(), any(), anyLong());

            service.saveBid(user("SELL"), rfq.getId(), submit(line("L1", OFFER.toString(), "17.20", 150, null)));
            verify(events).bidSubmitted(eq(rfq), any(), eq(258_000L));
        }

        @Test
        void I5_theSubstituteOfferRulesApplyAndUnknownValuesAreNotChecked() {
            UUID sub = UUID.randomUUID();
            myOffers.add(new Offer(OFFER, A, P1, "FS-23", "ACTIVE", new BigDecimal("17.20"), null, 2, 100, 50));
            myOffers.add(new Offer(sub, A, UUID.randomUUID(), "FS-20", "ACTIVE", new BigDecimal("16.50"), null, 2, 1, 4));
            Bid.Substitute substitute = new Bid.Substitute(sub.toString(), "Folia 20", "FS-20", "dostępna", "16.50");
            // 150 fits the requested offer, but the substitute (the effective offer) is sold in fours
            assertCode(() -> service.saveBid(user("SELL"), rfq.getId(), submit(line("L1", OFFER.toString(), "17.20", 150,
                    substitute))), "OFFER_QTY_RULE");
            service.saveBid(user("SELL"), rfq.getId(), submit(line("L1", OFFER.toString(), "17.20", 152, substitute)));

            // MOQ / multiple not projected yet (offer upserted before the event carried them) → any quantity
            assertThat(new Offer(sub, A, null, "S", "ACTIVE", null, null, 1, null).offMultiple(new BigDecimal("7")))
                    .isFalse();
            assertThat(new Offer(sub, A, null, "S", "ACTIVE", null, null, 1, null, 1).offMultiple(new BigDecimal("7")))
                    .isFalse();
            assertThat(new Offer(sub, A, null, "S", "ACTIVE", null, null, 1, null, 6).offMultiple(null)).isFalse();
            assertThat(new Offer(sub, A, null, "S", "ACTIVE", null, null, 1, null, 6).offMultiple(new BigDecimal("12")))
                    .isFalse();
            assertThat(new Offer(sub, A, null, "S", "ACTIVE", null, null, 1, null, 6).offMultiple(new BigDecimal("12.5")))
                    .isTrue();
        }

        @Test
        void I5_partialQuantitiesOffAndARequestBelowTheMoqCannotBeBid() {
            rfq.setPartialQuantities(false);
            myOffers.add(new Offer(OFFER, A, P1, "FS-23", "ACTIVE", new BigDecimal("17.20"), null, 2, 500, null));
            assertCode(() -> service.saveBid(user("SELL"), rfq.getId(), submit(line("L1", OFFER.toString(), "17.20", 300,
                    null))), "PARTIAL_QTY_NOT_ALLOWED");
            // qtyOffered = qty = 400 is required, yet the MOQ is 500: the rule cannot be met → OFFER_QTY_RULE
            assertCode(() -> service.saveBid(user("SELL"), rfq.getId(), submit(line("L1", OFFER.toString(), "17.20", 400,
                    null))), "OFFER_QTY_RULE");
        }

        @Test
        void validityMustCoverSevenDaysAfterTheDeadline() {
            Instant min = rfq.getDeadline().plus(SellerRfqService.MIN_VALIDITY_AFTER_DEADLINE);
            assertCode(() -> service.saveBid(user("SELL"), rfq.getId(), new Dto.SaveBidPayload(null,
                    List.of(line("L1", "x", "17.20", 400, null)), min.minus(Duration.ofMinutes(61)), null, null, true)),
                    "BID_VALIDITY_TOO_SHORT");
            Dto.SellerBid ok = service.saveBid(user("SELL"), rfq.getId(), new Dto.SaveBidPayload(null,
                    List.of(line("L1", "x", "17.20", 400, null)), min.minus(Duration.ofMinutes(59)), null, null, true));
            assertThat(ok.validUntil()).isEqualTo(min.minus(Duration.ofMinutes(59)));
        }
    }

    // ================================================================== withdraw / my bids

    @Test
    void withdrawWhileOpenOnlyForSubmittedOrDraftBids() {
        Bid submitted = bid(rfq, A, Bid.SUBMITTED, "L1", "17.20", 400);
        when(store.findBid(submitted.getId())).thenReturn(Optional.of(submitted));
        service.withdraw(A, submitted.getId());
        assertThat(submitted.getStatus()).isEqualTo(Bid.WITHDRAWN);
        verify(events).bidWithdrawn(rfq, submitted);

        Bid draft = bid(rfq, A, Bid.DRAFT, "L1", "17.20", 400);
        when(store.findBid(draft.getId())).thenReturn(Optional.of(draft));
        service.withdraw(A, draft.getId());
        verify(events, never()).bidWithdrawn(rfq, draft);

        assertCode(() -> service.withdraw(B, submitted.getId()), "NOT_FOUND");
        assertCode(() -> service.withdraw(A, submitted.getId()), "BID_NOT_EDITABLE"); // already WITHDRAWN
        Bid orphan = bid(rfq, A, Bid.SUBMITTED, "L1", "17.20", 400);
        orphan.setRfqId(UUID.randomUUID());
        when(store.findBid(orphan.getId())).thenReturn(Optional.of(orphan));
        assertCode(() -> service.withdraw(A, orphan.getId()), "NOT_FOUND");
        rfq.setDeadline(NOW);
        assertCode(() -> service.withdraw(A, draft.getId()), "RFQ_NOT_OPEN");
        rfq.setStatus(Rfq.CLOSED);
        assertCode(() -> service.withdraw(A, draft.getId()), "RFQ_NOT_OPEN");
    }

    @Test
    void myBidsShowTheOpenCounterOnly() {
        Bid withCounter = bid(rfq, A, Bid.COUNTERED, "L1", "17.20", 400);
        Counter open = counter(withCounter, Counter.OPEN, Duration.ofHours(5));
        withCounter.setCounterId(open.getId());
        Bid stale = bid(rfq, A, Bid.SUBMITTED, "L2", "12.00", 100);
        Counter expired = counter(stale, Counter.OPEN, Duration.ofHours(-5));
        stale.setCounterId(expired.getId());
        Bid plain = bid(rfq, A, Bid.SUBMITTED, "L2", "12.00", 100);
        Bid lost = bid(rfq, A, Bid.SUBMITTED, "L2", "12.00", 100);
        lost.setRfqId(UUID.randomUUID());
        when(store.bidsOfSeller(A)).thenReturn(List.of(withCounter, stale, plain, lost));
        when(store.rfqsByIds(any())).thenReturn(List.of(rfq));
        when(directory.companies(any())).thenReturn(Map.of());

        List<Dto.SellerBid> bids = service.myBids(A);

        assertThat(bids).extracting(Dto.SellerBid::counterId).containsExactly(open.getId().toString(), null, null);
        assertThat(bids.getFirst().buyerName()).startsWith("Firma ");
    }

    // ================================================================== counter-offers

    Counter counter(Bid bid, String status, Duration dueIn, Counter.Line... lines) {
        Counter c = new Counter();
        c.setId(UUID.randomUUID());
        c.setRfqId(rfq.getId());
        c.setBidId(bid.getId());
        c.setSellerCompanyId(bid.getSellerCompanyId());
        c.setStatus(status);
        c.setCreatedAt(NOW.minus(Duration.ofHours(1)));
        c.setDueAt(NOW.plus(dueIn));
        c.setComment("Prosimy o rabat");
        c.setLines(new ArrayList<>(List.of(lines)));
        when(store.findCounter(c.getId())).thenReturn(Optional.of(c));
        when(store.findCounterForUpdate(c.getId())).thenReturn(Optional.of(c));
        when(store.findBid(bid.getId())).thenReturn(Optional.of(bid));
        return c;
    }

    @Nested
    class AnswerCounter {

        Bid bid;
        Counter c;

        @BeforeEach
        void negotiating() {
            rfq.setStatus(Rfq.NEGOTIATING);
            bid = bid(rfq, A, Bid.COUNTERED, "L1", "17.40", 400, "L2", "12.50", 100);
            bid.line("L2").setSubstitute(new Bid.Substitute("s", "Taśma 48", "T-48", "lepsza", "12.50"));
            c = counter(bid, Counter.OPEN, Duration.ofHours(48),
                    new Counter.Line("L1", "Folia", "17.40", "16.90", BigDecimal.valueOf(400), "14.000"),
                    new Counter.Line("L2", "Taśma", "12.50", "12.00", BigDecimal.valueOf(100), "10.000"),
                    new Counter.Line("L9", "Gone", "5.00", "4.00", BigDecimal.ONE, "1.000"));
        }

        Dto.AnswerCounterPayload answers(Dto.CounterLineAnswer... answers) {
            return new Dto.AnswerCounterPayload(c.getId().toString(), List.of(answers), null);
        }

        @Test
        void silenceOnALineMeansAcceptAndAllAcceptIsAccepted() {
            rfq.getShortlist().add(A.toString());
            service.answerCounter(A, c.getId(), new Dto.AnswerCounterPayload(null, null, null));

            assertThat(bid.line("L1").getUnitPrice()).isEqualTo("16.90");
            assertThat(bid.line("L2").getSubstitute().unitPrice()).isEqualTo("12.00");
            assertThat(bid.line("L2").getUnitPrice()).isEqualTo("12.50"); // substitute carries the price
            assertThat(bid.getStatus()).isEqualTo(Bid.SHORTLISTED);
            assertThat(c.getAnswers()).extracting(Counter.Answer::answer).containsOnly("ACCEPT");
            assertThat(c.getAnswerComment()).isEmpty();
            verify(events).counterAnswered(rfq, c, "ACCEPTED", 1);
            verify(store).saveBidRevision(bid);
        }

        @Test
        void rejectingEverythingKeepsMyPricesEvenBelowTheMarginPolicy() {
            c.getLines().set(0, new Counter.Line("L1", "Folia", "17.40", "16.90", BigDecimal.valueOf(400), "17.300"));
            rfq.setStatus(Rfq.CLOSED);
            service.answerCounter(A, c.getId(), answers(new Dto.CounterLineAnswer("L1", "REJECT", null),
                    new Dto.CounterLineAnswer("L2", "REJECT", null), new Dto.CounterLineAnswer("L9", "REJECT", null)));

            assertThat(bid.line("L1").getUnitPrice()).isEqualTo("17.40");
            assertThat(rfq.getStatus()).isEqualTo(Rfq.CLOSED);
            verify(events).counterAnswered(rfq, c, "REJECTED", 1);
        }

        @Test
        void T_RFQ_08_revisedPriceMustLieBetweenBuyerAndMyPrice() {
            assertCode(() -> service.answerCounter(A, c.getId(), answers(new Dto.CounterLineAnswer("L1", "NEW_PRICE",
                    "16.89"))), "COUNTER_ANSWER_OUT_OF_RANGE");
            assertCode(() -> service.answerCounter(A, c.getId(), answers(new Dto.CounterLineAnswer("L1", "NEW_PRICE",
                    null))), "COUNTER_ANSWER_OUT_OF_RANGE");
            assertCode(() -> service.answerCounter(A, c.getId(), answers(new Dto.CounterLineAnswer("L1", "MAYBE",
                    null))), "VALIDATION_ERROR");

            service.answerCounter(A, c.getId(), new Dto.AnswerCounterPayload(null, List.of(
                    new Dto.CounterLineAnswer("L1", "NEW_PRICE", "17,10"), new Dto.CounterLineAnswer("L2", null, null),
                    new Dto.CounterLineAnswer("L9", "REJECT", null)), "ostatnia cena"));
            assertThat(bid.line("L1").getUnitPrice()).isEqualTo("17.10");
            assertThat(c.getAnswers().getFirst()).isEqualTo(new Counter.Answer("L1", "NEW_PRICE", "17.10"));
            assertThat(c.getAnswers().get(1).newPrice()).isNull();
            assertThat(rfq.getStatus()).isEqualTo(Rfq.CLOSED);
            verify(events).counterAnswered(rfq, c, "REVISED", 1);
        }

        @Test
        void onlyMyOpenCounterCanBeAnswered() {
            assertCode(() -> service.answerCounter(B, c.getId(), answers()), "NOT_FOUND");
            c.setStatus(Counter.ANSWERED);
            assertCode(() -> service.answerCounter(A, c.getId(), answers()), "COUNTER_EXPIRED");
            c.setStatus(Counter.OPEN);
            when(store.findBid(bid.getId())).thenReturn(Optional.empty());
            assertCode(() -> service.answerCounter(A, c.getId(), answers()), "NOT_FOUND");
            c.setRfqId(UUID.randomUUID());
            assertCode(() -> service.answerCounter(A, c.getId(), answers()), "NOT_FOUND");
            verify(events, never()).counterAnswered(any(), any(), anyString(), any());
        }

        @Test
        void counterViewsListOpenFirstAndHideNothingFromTheSellerItself() {
            Bid other = bid(rfq, A, Bid.SUBMITTED, "L1", "17.40", 400);
            Counter answered = counter(other, Counter.ANSWERED, Duration.ofHours(-3),
                    new Counter.Line("L1", "Folia", "17.40", "16.90", BigDecimal.TEN, "14.000"));
            answered.setAnswers(List.of(new Counter.Answer("L1", "REJECT", null)));
            Counter foreignRfq = counter(other, Counter.OPEN, Duration.ofHours(3));
            foreignRfq.setRfqId(UUID.randomUUID());
            when(store.countersOfSeller(A)).thenReturn(List.of(answered, c, foreignRfq));
            when(store.rfqsByIds(any())).thenReturn(List.of(rfq));
            when(directory.companies(any())).thenReturn(Map.of(BUYER, seller(BUYER, "Bałtyk", false)));

            List<Dto.CounterOffer> list = service.myCounters(A);

            assertThat(list).extracting(Dto.CounterOffer::id).containsExactly(c.getId().toString(),
                    answered.getId().toString());
            assertThat(list.getFirst().buyerName()).isEqualTo("Bałtyk");
            assertThat(list.getFirst().comment()).isEqualTo("Prosimy o rabat");
            assertThat(list.get(1).answers()).hasSize(1);
            assertThat(list.get(1).comment()).isEmpty();

            Dto.CounterOfferView view = service.counter(A, c.getId());
            assertThat(view.status()).isEqualTo(Counter.OPEN);
            assertThat(view.draft()).isNull();
            assertThat(view.otherLines()).isEqualTo(new Dto.OtherLines("0.00", "0.00"));
            assertThat(view.lines()).extracting(Dto.CounterLine::unitCost).contains("14.000");
            assertThat(service.counter(A, answered.getId()).draft().answers()).hasSize(1);
            assertCode(() -> service.counter(B, c.getId()), "NOT_FOUND");
            assertCode(() -> service.counter(A, foreignRfq.getId()), "NOT_FOUND");
        }
    }

    @Test
    void marginWithoutPriceOrCostIsZero() {
        assertThat(SellerRfqService.marginPct("0", "1.000")).isZero();
        assertThat(SellerRfqService.marginPct("10.00", null)).isZero();
        assertThat(SellerRfqService.marginPct("10.00", "9.000")).isEqualTo(10.0);
    }
}
