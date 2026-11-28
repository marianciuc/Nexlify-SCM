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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Buyer side of the tender FSM (T-RFQ-01, note 23 §3): wizard draft → publish guards → cancel, Q&A, evaluation
 * (weights, shortlist, mode/plan), counter-offer guards (T-RFQ-08), delivery re-quote and the award variants
 * (early award, re-award of failed lines, substitutes — T-RFQ-02/06/07/11).
 */
class BuyerRfqLifecycleTest {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String LOCATION = "20000000-0000-0000-0000-000000000011";
    static final UUID C = UUID.fromString("00000000-0000-0000-0000-000000000040");

    RfqStore store = mock(RfqStore.class);
    DirectoryStore directory = mock(DirectoryStore.class);
    RfqEvents events = mock(RfqEvents.class);
    BuyerLocations locations = mock(BuyerLocations.class);
    List<Award> saved = new ArrayList<>();
    BuyerRfqService service;
    Rfq rfq;
    Bid bidA;
    Bid bidB;
    Company buyerCompany = new Company(BUYER, "Bałtyk", "Bałtyk Sp. z o.o.", "Gdańsk", "584", true, false, true,
            false, null, null, null, null, true, List.of(), null, "Magazyn", "ul. Hutnicza 40", "Gdynia");

    @BeforeEach
    void setUp() {
        service = new BuyerRfqService(store, directory, new RfqViews(store, directory), events,
                Clock.fixed(NOW, ZoneOffset.UTC), JSON, locations);
        rfq = closedRfq(true);
        bidA = bid(rfq, A, Bid.SUBMITTED, "L1", "17.20", 400, "L2", "12.50", 100, "L3", "149.00", 30);
        bidB = bid(rfq, B, Bid.SUBMITTED, "L1", "16.60", 400, "L2", "11.40", 100);
        when(store.findRfqForUpdate(rfq.getId())).thenReturn(Optional.of(rfq));
        when(store.findRfq(rfq.getId())).thenReturn(Optional.of(rfq));
        when(store.bidsOfRfq(rfq.getId())).thenAnswer(i -> List.of(bidA, bidB));
        when(store.awardsOfRfq(rfq.getId())).thenAnswer(i -> saved);
        org.mockito.Mockito.doAnswer(i -> saved.add(i.getArgument(0))).when(store).saveAward(any());
        when(directory.companies(any())).thenReturn(Map.of(A, seller(A, "Agro-Pol", false), B, seller(B, "Mega-Trade", false)));
        when(directory.companyOrUnknown(any())).thenAnswer(i -> Company.unknown(i.getArgument(0)));
        when(directory.companyOrUnknown(BUYER)).thenReturn(buyerCompany);
        when(locations.defaultLocationId(BUYER)).thenReturn(Optional.of(LOCATION));
        when(store.nextNumber(anyString())).thenReturn("ZO/2026/11/0019");
    }

    static CurrentUser user(String... capabilities) {
        return new CurrentUser(UUID.randomUUID(), BUYER, Set.of("PURCHASER"), Set.of(capabilities));
    }

    static Dto.BuyerRfqParams params(String title, Instant deadline, String scope, Boolean awardPerLine) {
        return new Dto.BuyerRfqParams(title, deadline, "eur", scope, true, false, null, awardPerLine, true);
    }

    static Rfq.RfqLine input(String id, String source, String productId, BigDecimal qty) {
        Rfq.RfqLine l = new Rfq.RfqLine();
        l.setId(id);
        l.setSource(source);
        l.setMasterProductId(productId);
        l.setQuantity(qty);
        l.setName(null);
        l.setSpecification(null);
        l.setCategory(null);
        l.setUnit(" ");
        l.setTargetPrice("17,5");
        return l;
    }

    // ================================================================== wizard

    @Nested
    class Draft {

        final UUID product = UUID.randomUUID();

        @BeforeEach
        void catalog() {
            when(directory.products(any())).thenReturn(Map.of(product,
                    new Product(product, "Folia stretch 23 µm", "5901234000017", "Opakowania › Folie", "szt.", "ACTIVE")));
            when(directory.offersOfProducts(any())).thenReturn(List.of(
                    new Offer(UUID.randomUUID(), A, product, "A-1", "ACTIVE", new BigDecimal("16.504"), null, 2, null),
                    new Offer(UUID.randomUUID(), B, product, "B-1", "ACTIVE", new BigDecimal("15"), null, 3, null),
                    new Offer(UUID.randomUUID(), B, product, "B-2", "ACTIVE", null, null, 3, null),
                    new Offer(UUID.randomUUID(), C, product, "C-1", "PAUSED", new BigDecimal("1"), null, 3, null)));
            when(directory.sellers()).thenReturn(List.of(seller(A, "Agro-Pol", false), seller(B, "Mega-Trade", false),
                    buyerCompany));
        }

        @Test
        void createNormalizesLinesFromTheCatalogAndNeverTrustsTheUi() {
            Rfq.RfqLine catalog = input(null, "CATALOG", product.toString(), new BigDecimal("400.000"));
            Rfq.RfqLine dup = input("X", "CATALOG", "not-a-uuid", BigDecimal.ONE);
            Rfq.RfqLine dup2 = input("X", "WHATEVER", null, BigDecimal.ONE);
            Rfq.RfqLine free = input("F", "DESCRIPTIVE", product.toString(), BigDecimal.TEN);
            free.setGtin("5900000000000");
            free.setMarket(new Rfq.Market(9, "1.00"));
            catalog.setAwardStatus(Rfq.LINE_AWARDED); // server-owned (note 23 §3): a forged value is reset
            catalog.setAwardedQuantity(BigDecimal.TEN);
            Dto.SaveRfqDraftPayload payload = new Dto.SaveRfqDraftPayload(null,
                    params("  Folie  ", NOW.plus(Duration.ofDays(3)), "PUBLIC", false),
                    new ArrayList<>(List.of(catalog, dup, dup2, free)),
                    List.of(A.toString(), "junk", BUYER.toString(), A.toString()));

            Dto.BuyerRfq view = service.saveDraft(user("BUY"), null, payload);

            ArgumentCaptor<Rfq> inserted = ArgumentCaptor.forClass(Rfq.class);
            verify(store).insertRfq(inserted.capture());
            Rfq r = inserted.getValue();
            assertThat(r.getNumber()).isEqualTo("ZO/2026/11/0019");
            assertThat(r.getStatus()).isEqualTo(Rfq.DRAFT);
            assertThat(r.getDeliveryLocationId()).isEqualTo(LOCATION);
            assertThat(r.getDeliveryBy()).isEqualTo(NOW.plus(BuyerRfqService.DEFAULT_DELIVERY));
            assertThat(r.getTitle()).isEqualTo("Folie");
            assertThat(r.getCurrency()).isEqualTo("EUR");
            assertThat(r.isAwardPerLine()).isFalse();
            assertThat(r.getMode()).isEqualTo("Total");
            assertThat(r.isPartialQuantities()).isFalse();
            assertThat(r.isSubstitutesAllowed()).isTrue();
            assertThat(r.isEarlyAward()).isTrue();
            assertThat(r.getInvitedSellerIds()).containsExactly(A.toString());
            assertThat(r.getCategory()).isEqualTo("Opakowania");
            assertThat(r.getReachCount()).isEqualTo(2); // PUBLIC: every seller except the buyer itself

            Rfq.RfqLine l1 = r.getLines().getFirst();
            assertThat(l1.getId()).isNotBlank();
            assertThat(l1.getName()).isEqualTo("Folia stretch 23 µm");
            assertThat(l1.getGtin()).isEqualTo("5901234000017");
            assertThat(l1.getCategory()).isEqualTo("Opakowania › Folie");
            assertThat(l1.getQuantity()).isEqualByComparingTo("400").hasToString("400");
            assertThat(l1.getUnit()).isEqualTo("szt.");
            assertThat(l1.getTargetPrice()).isEqualTo("17.50");
            assertThat(l1.getMarket()).isEqualTo(new Rfq.Market(3, "15.00")); // the PAUSED offer is not market
            assertThat(r.getLines()).allSatisfy(l -> {
                assertThat(l.getAwardStatus()).isEqualTo(Rfq.LINE_OPEN);
                assertThat(l.getAwardedQuantity()).isZero();
            });
            assertThat(r.getLines()).extracting(Rfq.RfqLine::getId).doesNotHaveDuplicates().hasSize(4);
            assertThat(r.getLines().get(1).getMarket()).isNull(); // unknown product id → no market hint
            assertThat(r.getLines().get(2).getSource()).isEqualTo("CATALOG");
            Rfq.RfqLine f = r.getLines().get(3);
            assertThat(f.getMasterProductId()).isNull();
            assertThat(f.getGtin()).isNull();
            assertThat(f.getMarket()).isNull();
            assertThat(view.status()).isEqualTo(Rfq.DRAFT);
        }

        @Test
        void unknownScopeAndNegativeQuantityAreRejected() {
            assertCode(() -> service.saveDraft(user("BUY"), null, new Dto.SaveRfqDraftPayload(null,
                    params("T", null, "WORLD", null), List.of(), null)), "RFQ_SCOPE_INVALID");
            assertCode(() -> service.saveDraft(user("BUY"), null, new Dto.SaveRfqDraftPayload(null, null,
                    List.of(input("L", "CATALOG", null, BigDecimal.valueOf(-1))), null)), "RFQ_LINE_INVALID");
            assertCode(() -> service.saveDraft(user("BUY"), null, new Dto.SaveRfqDraftPayload(null, null,
                    List.of(input("L", "CATALOG", null, null)), null)), "RFQ_LINE_INVALID");
            verify(store, never()).insertRfq(any());
        }

        @Test
        void updateOnlyWhileDraftAndOnlyOwnTender() {
            assertCode(() -> service.saveDraft(user("BUY"), rfq.getId(), new Dto.SaveRfqDraftPayload(null, null,
                    null, null)), "RFQ_NOT_DRAFT");
            rfq.setStatus(Rfq.DRAFT);
            rfq.setScope("INVITED");
            Dto.BuyerRfq view = service.saveDraft(user("BUY"), rfq.getId(), new Dto.SaveRfqDraftPayload(null, null,
                    null, List.of(A.toString(), B.toString())));
            assertThat(view.lines()).isEmpty();
            assertThat(rfq.getCategory()).isEmpty();
            assertThat(rfq.getReachCount()).isEqualTo(2); // INVITED: just the invitations
            verify(store).updateRfq(rfq);

            UUID foreign = UUID.randomUUID();
            Rfq other = closedRfq(true);
            other.setBuyerCompanyId(foreign);
            when(store.findRfqForUpdate(other.getId())).thenReturn(Optional.of(other));
            assertCode(() -> service.saveDraft(user("BUY"), other.getId(), new Dto.SaveRfqDraftPayload(null, null,
                    null, null)), "NOT_FOUND");
            assertCode(() -> service.saveDraft(user("BUY"), UUID.randomUUID(), new Dto.SaveRfqDraftPayload(null,
                    null, null, null)), "NOT_FOUND");
        }

        @Test
        void categoryReachCountsMatchingSellersPlusInvitations() {
            rfq.setScope("CATEGORIES");
            rfq.setCategory("Opakowania");
            rfq.getInvitedSellerIds().add(C.toString());
            Company bhp = new Company(B, "BHP", "BHP", "Łódź", null, false, true, true, false, null, null, null, null,
                    false, List.of("BHP"), null, null, null, null);
            when(directory.sellers()).thenReturn(List.of(seller(A, "Agro-Pol", false), bhp));
            assertThat(service.reach(rfq)).isEqualTo(2); // A by category + invited C
            // RfqPublished.matchedSellerIds: the category match minus the invitations, other scopes none
            assertThat(service.matchedSellers(rfq)).containsExactly(A);
            rfq.getInvitedSellerIds().add(A.toString());
            assertThat(service.matchedSellers(rfq)).isEmpty();
            rfq.setScope("PUBLIC");
            assertThat(service.matchedSellers(rfq)).isEmpty();
        }
    }

    // ================================================================== publish / cancel / Q&A

    @Nested
    class Publish {

        @BeforeEach
        void draft() {
            rfq.setStatus(Rfq.DRAFT);
            rfq.setDeadline(NOW.plus(Duration.ofDays(2)));
            rfq.setDeliveryBy(NOW.plus(Duration.ofDays(1)));
        }

        @Test
        void publishesAValidDraftAndMovesDeliveryAfterTheDeadline() {
            Dto.BuyerRfq view = service.publish(user("BUY"), rfq.getId());

            assertThat(rfq.getStatus()).isEqualTo(Rfq.PUBLISHED);
            assertThat(rfq.getPublishedAt()).isEqualTo(NOW);
            assertThat(rfq.getDeliveryBy()).isEqualTo(rfq.getDeadline().plus(Duration.ofDays(7)));
            assertThat(view.status()).isEqualTo(Rfq.PUBLISHED);
            // until the deadline the author sees no prices (T-RFQ-04)
            assertThat(view.bids()).isNotEmpty().allSatisfy(b -> {
                assertThat(b.lines()).allSatisfy(l -> assertThat(l.unitPrice()).isEqualTo("0.00"));
                assertThat(b.delivery().total()).isEqualTo("0.00");
            });
            verify(events).published(eq(rfq), any());
        }

        @Test
        void onlyAVerifiedBuyingCompanyMayPublish() {
            assertCode(() -> service.publish(user("SELL"), rfq.getId()), "COMPANY_NOT_VERIFIED");
            Company unverified = new Company(BUYER, "X", "X", "", null, true, false, false, false, null, null, null,
                    null, true, List.of(), null, null, null, null);
            when(directory.company(BUYER)).thenReturn(Optional.of(unverified));
            assertCode(() -> service.publish(user("BUY"), rfq.getId()), "COMPANY_NOT_VERIFIED");
            Company blocked = new Company(BUYER, "X", "X", "", null, true, false, true, true, null, null, null,
                    null, true, List.of(), null, null, null, null);
            when(directory.company(BUYER)).thenReturn(Optional.of(blocked));
            assertCode(() -> service.publish(user("BUY"), rfq.getId()), "COMPANY_NOT_VERIFIED");
            when(directory.company(BUYER)).thenReturn(Optional.of(buyerCompany));
            service.publish(user("BUY"), rfq.getId());
            assertThat(rfq.getStatus()).isEqualTo(Rfq.PUBLISHED);
        }

        @Test
        void incompleteDraftsAreRejected() {
            rfq.setTitle(" ");
            assertCode(() -> service.publish(user("BUY"), rfq.getId()), "RFQ_INCOMPLETE");
            rfq.setTitle("Opakowania");
            rfq.line("L2").setName(" ");
            assertCode(() -> service.publish(user("BUY"), rfq.getId()), "RFQ_INCOMPLETE");
            rfq.line("L2").setName("Taśma");
            rfq.line("L2").setQuantity(BigDecimal.ZERO);
            assertCode(() -> service.publish(user("BUY"), rfq.getId()), "RFQ_INCOMPLETE");
            rfq.getLines().clear();
            assertCode(() -> service.publish(user("BUY"), rfq.getId()), "RFQ_INCOMPLETE");
            verify(events, never()).published(any(), any());
        }

        @Test
        void deadlineAtLeast24HoursAhead() {
            rfq.setDeadline(null);
            assertCode(() -> service.publish(user("BUY"), rfq.getId()), "RFQ_DEADLINE_TOO_SOON");
            rfq.setDeadline(NOW.plus(Duration.ofHours(23)));
            assertCode(() -> service.publish(user("BUY"), rfq.getId()), "RFQ_DEADLINE_TOO_SOON");
            rfq.setDeadline(NOW.plus(Duration.ofHours(24)));
            rfq.setDeliveryBy(null);
            service.publish(user("BUY"), rfq.getId());
            assertThat(rfq.getDeliveryBy()).isEqualTo(NOW.plus(Duration.ofDays(8)));
        }

        @Test
        void invitedScopeNeedsInvitationsAndPublishedIsNotADraft() {
            rfq.setScope("INVITED");
            assertCode(() -> service.publish(user("BUY"), rfq.getId()), "RFQ_NO_INVITATIONS");
            rfq.getInvitedSellerIds().add(A.toString());
            service.publish(user("BUY"), rfq.getId());
            assertThat(rfq.getReachCount()).isEqualTo(1);
            assertCode(() -> service.publish(user("BUY"), rfq.getId()), "RFQ_NOT_DRAFT");
        }
    }

    @Nested
    class Cancel {

        @Test
        void cancellingRejectsLiveBidsExpiresTheCounterAndNotifiesTheirSellers() {
            Bid withdrawn = bid(rfq, C, Bid.WITHDRAWN, "L1", "17.00", 400);
            Bid draft = bid(rfq, UUID.randomUUID(), Bid.DRAFT, "L1", "17.00", 400);
            bidA.setCounterId(UUID.randomUUID());
            when(store.bidsOfRfq(rfq.getId())).thenReturn(List.of(bidA, bidB, withdrawn, draft));
            Counter open = new Counter();
            open.setId(UUID.randomUUID());
            open.setSellerCompanyId(A);
            open.setDueAt(NOW.plus(Duration.ofHours(10)));
            rfq.setCounterId(open.getId());
            rfq.setStatus(Rfq.NEGOTIATING);
            when(store.findCounter(open.getId())).thenReturn(Optional.of(open));

            Dto.BuyerRfq view = service.cancel(BUYER, rfq.getId(), new Dto.CancelRfqPayload(null, "BUDGET", " cut "));

            assertThat(rfq.getStatus()).isEqualTo(Rfq.CANCELLED);
            assertThat(rfq.getCancel()).isEqualTo(new Rfq.Cancel("BUDGET", "cut", NOW));
            assertThat(bidA.getStatus()).isEqualTo(Bid.REJECTED);
            assertThat(bidA.getCounterId()).isNull();
            assertThat(withdrawn.getStatus()).isEqualTo(Bid.WITHDRAWN);
            assertThat(draft.getStatus()).isEqualTo(Bid.DRAFT);
            assertThat(open.getStatus()).isEqualTo(Counter.EXPIRED);
            assertThat(view.counter().status()).isEqualTo(Counter.EXPIRED);
            verify(events).cancelled(rfq, List.of(A, B));
        }

        @Test
        void draftCanBeCancelledWithoutReasonAnAwardedTenderCannot() {
            rfq.setStatus(Rfq.DRAFT);
            service.cancel(BUYER, rfq.getId(), null);
            assertThat(rfq.getCancel().reason()).isEqualTo("OTHER");
            assertThat(rfq.getCancel().message()).isEmpty();

            rfq.setStatus(Rfq.PUBLISHED);
            rfq.setCounterId(UUID.randomUUID()); // counter already gone
            service.cancel(BUYER, rfq.getId(), new Dto.CancelRfqPayload(null, null, null));
            assertThat(rfq.getStatus()).isEqualTo(Rfq.CANCELLED);

            for (String terminal : List.of(Rfq.AWARDED, Rfq.CANCELLED)) {
                rfq.setStatus(terminal);
                assertCode(() -> service.cancel(BUYER, rfq.getId(), null), "RFQ_INVALID_TRANSITION");
            }
        }

        @Test
        void answeredCounterIsNotTouchedOnCancel() {
            Counter answered = new Counter();
            answered.setId(UUID.randomUUID());
            answered.setSellerCompanyId(A);
            answered.setStatus(Counter.ANSWERED);
            answered.setDueAt(NOW.minusSeconds(1));
            rfq.setCounterId(answered.getId());
            when(store.findCounter(answered.getId())).thenReturn(Optional.of(answered));
            service.cancel(BUYER, rfq.getId(), null);
            assertThat(answered.getStatus()).isEqualTo(Counter.ANSWERED);
            verify(store, never()).saveCounter(any());
        }
    }

    @Nested
    class CloseEarly {

        @Test
        void publishedTenderClosesBeforeTheDeadlineAndNotifiesItsBidders() {
            rfq.setStatus(Rfq.PUBLISHED);
            rfq.setDeadline(NOW.plus(Duration.ofHours(20)));
            Bid withdrawn = bid(rfq, C, Bid.WITHDRAWN, "L1", "17.00", 400);
            Bid draft = bid(rfq, UUID.randomUUID(), Bid.DRAFT, "L1", "17.00", 400);
            when(store.bidsOfRfq(rfq.getId())).thenReturn(List.of(bidA, bidB, withdrawn, draft));

            Rfq closed = service.closeEarly(BUYER, rfq.getId());

            assertThat(closed).isSameAs(rfq);
            assertThat(rfq.getStatus()).isEqualTo(Rfq.CLOSED);
            assertThat(rfq.getClosedAt()).isEqualTo(NOW);
            assertThat(service.get(rfq).status()).isEqualTo(Rfq.CLOSED);
            assertThat(bidA.getStatus()).isEqualTo(Bid.SUBMITTED);
            verify(store).updateRfq(rfq);
            verify(events).closed(rfq, "BUYER", List.of(A, B));
        }

        @Test
        void onlyAPublishedTenderOfTheBuyerCanBeClosed() {
            for (String status : List.of(Rfq.DRAFT, Rfq.CLOSED, Rfq.NEGOTIATING, Rfq.AWARDED, Rfq.CANCELLED)) {
                rfq.setStatus(status);
                assertCode(() -> service.closeEarly(BUYER, rfq.getId()), "RFQ_INVALID_TRANSITION");
            }
            rfq.setStatus(Rfq.PUBLISHED);
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.closeEarly(C, rfq.getId()))
                    .isInstanceOf(com.marianciuc.nexifly.commons.error.NotFoundException.class);
            verify(events, never()).closed(any(), anyString(), any());
        }
    }

    @Test
    void answerQuestion() {
        Rfq.Question q = new Rfq.Question();
        q.setId("q1");
        q.setText("Kolor?");
        rfq.getQuestions().add(q);
        assertCode(() -> service.answerQuestion(BUYER, rfq.getId(), "q1", " "), "VALIDATION_ERROR");
        assertCode(() -> service.answerQuestion(BUYER, rfq.getId(), "q1", null), "VALIDATION_ERROR");
        assertCode(() -> service.answerQuestion(BUYER, rfq.getId(), "q9", "x"), "NOT_FOUND");
        Dto.BuyerRfq view = service.answerQuestion(BUYER, rfq.getId(), "q1", "  czarny ");
        assertThat(q.getAnswer()).isEqualTo("czarny");
        assertThat(q.getAnsweredAt()).isEqualTo(NOW);
        assertThat(view.questions().getFirst().answer()).isEqualTo("czarny");
    }

    // ================================================================== evaluation & counter-offer

    @Nested
    class Evaluation {

        JsonNode json(String s) {
            return JSON.readTree(s);
        }

        @Test
        void shortlistMovesBidsBetweenSubmittedAndShortlistedAfterTheDeadline() {
            bidB.setStatus(Bid.SHORTLISTED);
            service.patchEvaluation(BUYER, rfq.getId(), json("{\"weights\":{\"price\":0.5,\"leadTime\":0.2,"
                    + "\"completeness\":0.2,\"reliability\":0.1},\"shortlist\":[\"" + bidA.getId() + "\"]}"));
            assertThat(rfq.getWeights()).isEqualTo(new Rfq.Weights(0.5, 0.2, 0.2, 0.1));
            assertThat(rfq.getShortlist()).containsExactly(bidA.getId().toString());
            assertThat(bidA.getStatus()).isEqualTo(Bid.SHORTLISTED);
            assertThat(bidB.getStatus()).isEqualTo(Bid.SUBMITTED);
        }

        @Test
        void shortlistBeforeTheDeadlineIsOnlyRemembered() {
            rfq.setStatus(Rfq.PUBLISHED);
            service.patchEvaluation(BUYER, rfq.getId(), json("{\"shortlist\":[\"" + A + "\"],\"weights\":null}"));
            assertThat(rfq.getShortlist()).containsExactly(A.toString());
            assertThat(bidA.getStatus()).isEqualTo(Bid.SUBMITTED);
            assertThat(rfq.getWeights()).isEqualTo(Rfq.Weights.defaults());
        }

        @Test
        void aNewModeDropsTheHandMadePlanAnExplicitPlanReplacesIt() {
            rfq.setPlan(new ArrayList<>(List.of(plan("L1", A, 400, null))));
            rfq.setDeliveryRequote(new Rfq.Requote(NOW, Map.of()));
            service.patchEvaluation(BUYER, rfq.getId(), json("{\"mode\":\"PerItem\"}"));
            assertThat(rfq.getMode()).isEqualTo("PerItem");
            assertThat(rfq.getPlan()).isNull();
            assertThat(rfq.getDeliveryRequote()).isNull();

            service.patchEvaluation(BUYER, rfq.getId(), json("{\"mode\":\"PerItem\",\"plan\":[{\"rfqLineId\":\"L2\","
                    + "\"sellerId\":\"" + B + "\",\"quantity\":100}]}"));
            assertThat(rfq.getPlan()).containsExactly(new Rfq.PlanLine("L2", B.toString(), BigDecimal.valueOf(100), null));

            rfq.setDeliveryRequote(new Rfq.Requote(NOW, Map.of()));
            service.patchEvaluation(BUYER, rfq.getId(), json("{\"mode\":\"PerItem\"}")); // same mode keeps the plan
            assertThat(rfq.getPlan()).hasSize(1);
            assertThat(rfq.getDeliveryRequote()).isNotNull();

            service.patchEvaluation(BUYER, rfq.getId(), json("{\"plan\":null}"));
            assertThat(rfq.getPlan()).isNull();
            service.patchEvaluation(BUYER, rfq.getId(), null);
            verify(store, org.mockito.Mockito.times(5)).updateRfq(rfq);
        }

        @Test
        void unknownModeOrSplitWithoutPerLineAward() {
            assertCode(() -> service.patchEvaluation(BUYER, rfq.getId(), json("{\"mode\":\"Cheapest\"}")),
                    "VALIDATION_ERROR");
            rfq.setAwardPerLine(false);
            assertCode(() -> service.patchEvaluation(BUYER, rfq.getId(), json("{\"mode\":\"PerItem\"}")),
                    "SPLIT_NOT_ALLOWED");
            service.patchEvaluation(BUYER, rfq.getId(), json("{\"mode\":\"Total\"}"));
            assertThat(rfq.getMode()).isEqualTo("Total");
        }
    }

    @Nested
    class CounterOffer {

        Dto.SendCounterPayload payload(String seller, Integer hours, Dto.CounterLinePrice... lines) {
            return new Dto.SendCounterPayload(rfq.getId().toString(), seller, List.of(lines), null, hours);
        }

        @BeforeEach
        void bids() {
            when(store.findBid(rfq.getId(), A)).thenReturn(Optional.of(bidA));
            when(store.findBid(rfq.getId(), B)).thenReturn(Optional.of(bidB));
        }

        @Test
        void counterKeepsTheMarginOfUntouchedLinesAndClampsTheWindow() {
            UUID offerL1 = UUID.fromString(bidA.line("L1").getOfferId());
            when(directory.offers(any())).thenReturn(Map.of(offerL1, new Offer(offerL1, A, UUID.randomUUID(), "A-1",
                    "ACTIVE", new BigDecimal("17.20"), new BigDecimal("14.1234"), 2, null)));
            ArgumentCaptor<Counter> saved = ArgumentCaptor.forClass(Counter.class);

            service.sendCounter(BUYER, rfq.getId(), payload(A.toString(), 500,
                    new Dto.CounterLinePrice("L2", "12.00"), new Dto.CounterLinePrice("L9", "1.00")));

            verify(store).saveCounter(saved.capture());
            Counter c = saved.getValue();
            assertThat(c.getDueAt()).isEqualTo(NOW.plus(Duration.ofHours(168)));
            assertThat(c.getComment()).isEmpty();
            assertThat(c.getLines()).extracting(Counter.Line::rfqLineId).containsExactly("L2");
            assertThat(c.getLines().getFirst().unitCost()).isEqualTo("10.625"); // 85 % of 12,50 without a cost
            // untouched: L1 400 × 17,20 (cost 14,123 from the offer) + L3 30 × 149,00 (cost 85 % = 126,65)
            assertThat(c.getOtherRevenue()).isEqualTo("11350.00");
            // costs are rounded to grosze per unit: 400 × 14,12 + 30 × 126,65
            assertThat(c.getOtherCost()).isEqualTo("9447.50");
            assertThat(rfq.getCounterId()).isEqualTo(c.getId());
            assertThat(rfq.isCounterRoundUsed()).isTrue();
        }

        @Test
        void minimumWindowIsOneHourAndDefaultIs48() {
            service.sendCounter(BUYER, rfq.getId(), payload(B.toString(), 0, new Dto.CounterLinePrice("L1", "16.00")));
            ArgumentCaptor<Counter> saved = ArgumentCaptor.forClass(Counter.class);
            verify(store).saveCounter(saved.capture());
            assertThat(saved.getValue().getDueAt()).isEqualTo(NOW.plus(Duration.ofHours(1)));
            assertThat(saved.getValue().getOtherRevenue()).isEqualTo("1140.00");
        }

        @Test
        void guards() {
            rfq.setCounterId(UUID.randomUUID());
            assertCode(() -> service.sendCounter(BUYER, rfq.getId(), payload(A.toString(), null,
                    new Dto.CounterLinePrice("L2", "12.00"))), "COUNTER_ROUND_USED");
            rfq.setCounterId(null);
            rfq.setStatus(Rfq.PUBLISHED);
            assertCode(() -> service.sendCounter(BUYER, rfq.getId(), payload(A.toString(), null,
                    new Dto.CounterLinePrice("L2", "12.00"))), "RFQ_INVALID_TRANSITION");
            rfq.setStatus(Rfq.CLOSED);
            assertCode(() -> service.sendCounter(BUYER, rfq.getId(), payload("junk", null,
                    new Dto.CounterLinePrice("L2", "12.00"))), "BID_EXPIRED");
            assertCode(() -> service.sendCounter(BUYER, rfq.getId(), payload(C.toString(), null,
                    new Dto.CounterLinePrice("L2", "12.00"))), "BID_EXPIRED");
            bidB.setStatus(Bid.WITHDRAWN);
            assertCode(() -> service.sendCounter(BUYER, rfq.getId(), payload(B.toString(), null,
                    new Dto.CounterLinePrice("L2", "11.00"))), "BID_EXPIRED");
            bidB.setStatus(Bid.SUBMITTED);
            bidB.setValidUntil(NOW);
            assertCode(() -> service.sendCounter(BUYER, rfq.getId(), payload(B.toString(), null,
                    new Dto.CounterLinePrice("L2", "11.00"))), "BID_EXPIRED");
            when(directory.companyOrUnknown(A)).thenReturn(seller(A, "Agro-Pol", true));
            assertCode(() -> service.sendCounter(BUYER, rfq.getId(), payload(A.toString(), null,
                    new Dto.CounterLinePrice("L2", "12.00"))), "BID_EXPIRED");
            verify(events, never()).counterSent(any(), any());
        }

        @Test
        void emptyOrInvalidCounterLines() {
            bidA.line("L3").setSkipped(true);
            assertCode(() -> service.sendCounter(BUYER, rfq.getId(), payload(A.toString(), null,
                    new Dto.CounterLinePrice("L3", "100.00"))), "COUNTER_EMPTY");
            assertCode(() -> service.sendCounter(BUYER, rfq.getId(), new Dto.SendCounterPayload(null, A.toString(),
                    null, "x", null)), "COUNTER_EMPTY");
            assertCode(() -> service.sendCounter(BUYER, rfq.getId(), payload(A.toString(), null,
                    new Dto.CounterLinePrice("L1", "0"))), "COUNTER_PRICE_INVALID");
            assertCode(() -> service.sendCounter(BUYER, rfq.getId(), payload(A.toString(), null,
                    new Dto.CounterLinePrice("L1", "18.00"))), "COUNTER_PRICE_INVALID");
        }
    }

    // ================================================================== re-quote & award variants

    @Test
    void requoteComparesTheBidDeliveryWithAFreshQuotePerFutureOrder() {
        List<Dto.DeliveryRequoteRow> rows = service.requote(BUYER, rfq.getId(),
                List.of(plan("L1", A, 400, null), plan("L3", A, 30, "x"), plan("L2", B, 100, null)));

        assertThat(rows).extracting(Dto.DeliveryRequoteRow::sellerName).containsExactly("Agro-Pol", "Mega-Trade");
        assertThat(rows.getFirst().linesCount()).isEqualTo(2);
        assertThat(rows).allSatisfy(r -> assertThat(r.current()).isNotBlank());
        assertThat(service.requote(BUYER, rfq.getId(), null)).isEmpty();
        assertThat(BuyerRfqService.deliveryCity(Company.unknown(BUYER))).isEmpty();
        assertThat(BuyerRfqService.deliveryCity(buyerCompany)).isEqualTo("Gdynia");
    }

    @Test
    void acceptedRequoteOverridesTheDeliveryOfTheAwardWhileFresh() {
        service.acceptRequote(BUYER, rfq.getId(), List.of(
                new Dto.DeliveryRequoteRow(A.toString(), "Agro-Pol", 2, "420.00", "333,30"),
                new Dto.DeliveryRequoteRow(null, "?", 1, "1", "1.00"),
                new Dto.DeliveryRequoteRow(B.toString(), "Mega-Trade", 1, "1", "n/a")));
        assertThat(rfq.getDeliveryRequote()).isEqualTo(new Rfq.Requote(NOW, Map.of(A.toString(), "333.30")));

        service.award(user("BUY"), rfq.getId(), new Dto.AwardRfqPayload(null, List.of(plan("L1", A, 400, null),
                plan("L2", A, 100, null), plan("L3", A, 30, UUID.randomUUID().toString())), "Total"));
        assertThat(saved.getFirst().getDeliveryNet()).isEqualTo("333.30");
        assertThat(rfq.getDeliveryRequote()).isNull();

        service.acceptRequote(BUYER, rfq.getId(), null);
        assertThat(rfq.getDeliveryRequote().prices()).isEmpty();
    }

    @Test
    void staleRequoteIsIgnored() {
        rfq.setDeliveryRequote(new Rfq.Requote(NOW.minus(Duration.ofMinutes(31)), Map.of(A.toString(), "1.00")));
        service.award(user("BUY"), rfq.getId(), new Dto.AwardRfqPayload(null, List.of(plan("L1", A, 400, null)),
                null));
        assertThat(saved.getFirst().getDeliveryNet()).isNotEqualTo("1.00");
    }

    @Test
    void earlyAwardBeforeTheDeadlineOnceEveryLineIsQuoted() {
        rfq.setStatus(Rfq.PUBLISHED);
        rfq.setEarlyAward(true);
        rfq.setDeliveryBy(null);
        Dto.AwardRfqResult result = service.award(user("BUY"), rfq.getId(), new Dto.AwardRfqPayload(null,
                List.of(plan("L1", A, 400, null), plan("L2", A, 100, null),
                        plan("L3", A, 30, UUID.randomUUID().toString()), plan("L2", B, 0, null)), "Total"));
        assertThat(rfq.getStatus()).isEqualTo(Rfq.AWARDED);
        assertThat(result.orders()).hasSize(1);
        assertThat(saved.getFirst().getWindowStart()).isEqualTo(Instant.parse("2026-12-03T07:00:00Z"));

        bidA.line("L3").setSkipped(true);
        rfq.setStatus(Rfq.PUBLISHED);
        assertCode(() -> service.award(user("BUY"), rfq.getId(), new Dto.AwardRfqPayload(null,
                List.of(plan("L1", A, 400, null)), "Total")), "RFQ_INVALID_TRANSITION");
    }

    @Test
    void T_RFQ_07_reAwardOfFailedLinesKeepsThePreviousAwardAndRejectsOtherLines() {
        Rfq.AwardResult previous = new Rfq.AwardResult();
        previous.getAwardIds().add("award-1");
        previous.getFailedLineIds().addAll(List.of("L2", "L3"));
        previous.setTotalNet("6880.00");
        previous.setBestWholeNet("13020.00");
        previous.setBestWholeSeller("Agro-Pol");
        rfq.setAward(previous);
        rfq.setStatus(Rfq.AWARDED);

        assertCode(() -> service.award(user("BUY"), rfq.getId(), new Dto.AwardRfqPayload(null,
                List.of(plan("L1", B, 400, null)), "PerItem")), "AWARD_LINE_INVALID");

        service.award(user("BUY"), rfq.getId(), new Dto.AwardRfqPayload(null, List.of(plan("L2", B, 100, null)),
                "PerItem"));

        Rfq.AwardResult result = rfq.getAward();
        assertThat(result.getAwardIds()).hasSize(2).startsWith("award-1");
        assertThat(result.getFailedLineIds()).containsExactly("L3");
        assertThat(result.getTotalNet()).isEqualTo(net(saved.getFirst(), 6_880_00));
        assertThat(result.getBestWholeSeller()).isEqualTo("Agro-Pol");
        assertThat(result.getBestWholeNet()).isEqualTo("13020.00");
        assertThat(bidB.getStatus()).isEqualTo(Bid.PARTIALLY_ACCEPTED);
        assertThat(bidA.getStatus()).isEqualTo(Bid.REJECTED);
        // A lost its last line in this decision → RfqAwarded.notAwardedSellerIds
        verify(events).awarded(eq(rfq), any(Award.class), eq("PerItem"), eq(List.of(A)));

        rfq.getAward().getFailedLineIds().clear();
        assertCode(() -> service.award(user("BUY"), rfq.getId(), new Dto.AwardRfqPayload(null,
                List.of(plan("L3", A, 30, "x")), "PerItem")), "RFQ_INVALID_TRANSITION");
    }

    @Test
    void reAwardDoesNotNameABidderThatHadAlreadyLost() {
        Rfq.AwardResult previous = new Rfq.AwardResult();
        previous.getAwardIds().add("award-1");
        previous.getFailedLineIds().addAll(List.of("L2", "L3"));
        previous.setTotalNet("6880.00");
        rfq.setAward(previous);
        rfq.setStatus(Rfq.AWARDED);
        bidA.setStatus(Bid.REJECTED); // told on the first decision

        service.award(user("BUY"), rfq.getId(), new Dto.AwardRfqPayload(null, List.of(plan("L2", B, 100, null)),
                "PerItem"));

        verify(events).awarded(eq(rfq), any(Award.class), eq("PerItem"), eq(List.of()));
    }

    static String net(Award a, long previousCents) {
        return com.marianciuc.nexifly.rfq.domain.Cents.str(previousCents
                + com.marianciuc.nexifly.rfq.domain.Cents.of(a.getGoodsNet())
                + com.marianciuc.nexifly.rfq.domain.Cents.of(a.getDeliveryNet()));
    }

    @Test
    void T_RFQ_02_substituteAwardDeliversTheSubstituteProductWithItsSkuAndGtin() {
        UUID subOffer = UUID.randomUUID();
        UUID subProduct = UUID.randomUUID();
        bidA.line("L1").setSubstitute(new Bid.Substitute(subOffer.toString(), "Folia 20 µm", "FS-20", "cheaper",
                "16.00"));
        when(directory.offers(any())).thenReturn(Map.of(subOffer, new Offer(subOffer, A, subProduct, "FS-20-OFFER",
                "ACTIVE", new BigDecimal("16.00"), null, 2, null)));
        when(directory.products(any())).thenReturn(Map.of(subProduct, new Product(subProduct, "Folia 20", "5900000000020",
                "Opakowania", "szt.", "ACTIVE")));
        when(directory.companies(any())).thenReturn(Map.of(A, new Company(A, "Ryzyko", "Ryzyko", "Szczecin", "1",
                false, true, true, false, 35.0, null, null, null, true, List.of(), null, null, null, null)));

        service.award(user("BUY"), rfq.getId(), new Dto.AwardRfqPayload(null, List.of(plan("L1", A, 400, null)),
                "Total"));

        Award a = saved.getFirst();
        assertThat(a.isRiskReview()).isTrue(); // reliability 35 < 40
        Award.Line line = a.getLines().getFirst();
        assertThat(line.masterProductId()).isEqualTo(subProduct.toString());
        assertThat(line.offerId()).isEqualTo(subOffer.toString());
        assertThat(line.sku()).isEqualTo("FS-20");
        assertThat(line.productName()).isEqualTo("Line L1 (Folia 20 µm)");
        assertThat(line.gtin()).isEqualTo("5900000000020");
        assertThat(line.unitPrice()).isEqualTo("16.00");
        assertThat(line.lineNet()).isEqualTo("6400.00");
    }

    @Test
    void T_RFQ_11_freeTextLineMappedToAKnownProductTakesItsNameAndGtin() {
        UUID mapped = UUID.randomUUID();
        UUID offerL1 = UUID.fromString(bidA.line("L1").getOfferId());
        UUID offerProduct = UUID.randomUUID();
        rfq.line("L1").setMasterProductId(null);
        when(directory.offers(any())).thenReturn(Map.of(offerL1, new Offer(offerL1, A, offerProduct, "A-SKU",
                "ACTIVE", null, null, 2, null)));
        when(directory.products(any())).thenReturn(Map.of(mapped, new Product(mapped, "Karton 60×40", " ", "Opakowania",
                "szt.", "PROVISIONAL")));

        service.award(user("BUY"), rfq.getId(), new Dto.AwardRfqPayload(null, List.of(plan("L1", A, 400, null),
                plan("L3", A, 30, mapped.toString())), "PerItem"));

        Award a = saved.getFirst();
        assertThat(a.getLines().get(0).masterProductId()).isEqualTo(offerProduct.toString()); // from the offer
        assertThat(a.getLines().get(0).sku()).isEqualTo("A-SKU");
        assertThat(a.getLines().get(1).productName()).isEqualTo("Karton 60×40");
        assertThat(a.getLines().get(1).masterProductId()).isEqualTo(mapped.toString());
        assertThat(a.getLines().get(1).gtin()).isNull(); // blank GTIN of the proposal → null, never the SKU
    }

    @Test
    void awardWithNonUuidIdsDoesNotFailOnTheDirectoryLookup() {
        // regression: the directory answers Map.of() for an empty id set, whose get(null) throws NPE
        rfq.line("L1").setMasterProductId("legacy-product");
        bidA.line("L1").setOfferId("legacy-offer");
        when(directory.offers(any())).thenReturn(Map.of());
        when(directory.products(any())).thenReturn(Map.of());

        service.award(user("BUY"), rfq.getId(), new Dto.AwardRfqPayload(null, List.of(plan("L1", A, 400, null),
                plan("L3", A, 30, "proposal-without-uuid")), "PerItem"));

        Award a = saved.getFirst();
        assertThat(a.getLines()).extracting(Award.Line::masterProductId)
                .containsExactly("legacy-product", "proposal-without-uuid");
        assertThat(a.getLines()).extracting(Award.Line::sku).containsOnlyNulls();
    }

    @Test
    void awardPlanGuards() {
        rfq.setStatus(Rfq.NEGOTIATING);
        assertCode(() -> service.award(user("BUY"), rfq.getId(), new Dto.AwardRfqPayload(null,
                List.of(plan("L1", C, 400, null)), "Total")), "BID_EXPIRED");
        assertCode(() -> service.award(user("BUY"), rfq.getId(), new Dto.AwardRfqPayload(null,
                List.of(new Rfq.PlanLine("L1", "junk", BigDecimal.ONE, null)), "Total")), "BID_EXPIRED");
        assertCode(() -> service.award(user("BUY"), rfq.getId(), new Dto.AwardRfqPayload(null,
                List.of(plan("L9", A, 1, null)), "Total")), "AWARD_LINE_INVALID");
        assertCode(() -> service.award(user("BUY"), rfq.getId(), new Dto.AwardRfqPayload(null,
                List.of(plan("L3", B, 1, null)), "Total")), "AWARD_QTY_EXCEEDED"); // B did not quote L3
        assertCode(() -> service.award(user("BUY"), rfq.getId(), new Dto.AwardRfqPayload(null,
                List.of(plan("L3", A, 1, " ")), "Total")), "FREE_TEXT_UNMAPPED");
        assertCode(() -> service.award(user("BUY"), rfq.getId(), new Dto.AwardRfqPayload(null, null, "Total")),
                "AWARD_EMPTY");
        assertCode(() -> service.award(user("BUY"), rfq.getId(), new Dto.AwardRfqPayload(null,
                List.of(new Rfq.PlanLine("L1", A.toString(), null, null)), "Total")), "AWARD_EMPTY");
        verify(events, never()).awarded(any(), any(), anyString(), any());
    }

    @Test
    void I11_anAwardLineIsNotLessThanTheOfferMoq() {
        // split of L1 (400): A 360 + B 40; B's offer MOQ decides, an unknown MOQ (null) is not checked
        UUID offerA = UUID.fromString(bidA.line("L1").getOfferId());
        UUID offerB = UUID.fromString(bidB.line("L1").getOfferId());
        List<Rfq.PlanLine> split = List.of(plan("L1", A, 360, null), plan("L1", B, 40, null));
        when(directory.offers(any())).thenReturn(Map.of(
                offerA, new Offer(offerA, A, null, "A-1", "ACTIVE", null, null, 2, null),
                offerB, new Offer(offerB, B, null, "B-1", "ACTIVE", null, null, 3, 50)));
        assertCode(() -> service.award(user("BUY"), rfq.getId(), new Dto.AwardRfqPayload(null, split, "PerItem")),
                "OFFER_QTY_RULE");
        verify(events, never()).awarded(any(), any(), anyString(), any());
        assertThat(rfq.getStatus()).isNotEqualTo(Rfq.AWARDED);

        // exactly the MOQ is allowed (≥), so is an offer whose MOQ is not projected yet
        when(directory.offers(any())).thenReturn(Map.of(
                offerA, new Offer(offerA, A, null, "A-1", "ACTIVE", null, null, 2, null),
                offerB, new Offer(offerB, B, null, "B-1", "ACTIVE", null, null, 3, 40)));
        service.award(user("BUY"), rfq.getId(), new Dto.AwardRfqPayload(null, split, "PerItem"));
        assertThat(rfq.getStatus()).isEqualTo(Rfq.AWARDED);
        assertThat(saved).hasSize(2);
    }

    @Test
    void offerMoqIsUnknownUntilProjectedAndComparedAsQuantity() {
        UUID id = UUID.randomUUID();
        assertThat(new Offer(id, A, null, "S", "ACTIVE", null, null, 1, null).belowMoq(BigDecimal.ONE)).isFalse();
        assertThat(new Offer(id, A, null, "S", "ACTIVE", null, null, 1, 10).belowMoq(new BigDecimal("9.5"))).isTrue();
        assertThat(new Offer(id, A, null, "S", "ACTIVE", null, null, 1, 10).belowMoq(BigDecimal.TEN)).isFalse();
        assertThat(new Offer(id, A, null, "S", "ACTIVE", null, null, 1, 10).belowMoq(null)).isFalse();
    }

    @Test
    void anExpiredLosingBidStaysExpiredAndTheCounterIsClosedByTheAward() {
        Bid expired = bid(rfq, C, Bid.EXPIRED, "L1", "10.00", 400);
        Bid withdrawn = bid(rfq, UUID.randomUUID(), Bid.WITHDRAWN, "L1", "10.00", 400);
        when(store.bidsOfRfq(rfq.getId())).thenReturn(List.of(bidA, bidB, expired, withdrawn));
        Counter open = new Counter();
        open.setId(UUID.randomUUID());
        open.setSellerCompanyId(B);
        open.setDueAt(NOW.plus(Duration.ofHours(1)));
        rfq.setCounterId(open.getId());
        when(store.findCounter(open.getId())).thenReturn(Optional.of(open));
        Award failed = new Award();
        failed.setId(UUID.randomUUID());
        failed.setSellerCompanyId(B);
        failed.setStatus(Award.FAILED);
        failed.getLines().add(new Award.Line("L2", null, null, null, "x", null, "szt.", BigDecimal.ONE, "1", "1", null));
        saved.add(failed);

        service.award(user("BUY"), rfq.getId(), new Dto.AwardRfqPayload(null, List.of(plan("L1", A, 400, null)),
                "Total"));

        assertThat(expired.getStatus()).isEqualTo(Bid.EXPIRED);
        assertThat(withdrawn.getStatus()).isEqualTo(Bid.WITHDRAWN);
        assertThat(bidB.getStatus()).isEqualTo(Bid.REJECTED); // a FAILED award does not count as won
        assertThat(open.getStatus()).isEqualTo(Counter.EXPIRED);
    }

    // ================================================================== reads

    @Test
    void summaryCountsRecentOffersAverageAndSavingsVsTarget() {
        Rfq draft = closedRfq(true);
        draft.setStatus(Rfq.DRAFT);
        Rfq other = closedRfq(true);
        other.setStatus(Rfq.PUBLISHED);
        when(store.rfqsOfBuyer(BUYER)).thenReturn(List.of(rfq, draft, other));
        bidB.setSubmittedAt(NOW.minus(Duration.ofDays(40)));
        Bid draftBid = bid(rfq, C, Bid.DRAFT, "L1", "1.00", 1);
        Bid unsent = bid(other, C, Bid.SUBMITTED, "L1", "1.00", 1);
        unsent.setSubmittedAt(null);
        when(store.bidsOfRfqs(List.of(rfq.getId(), other.getId()))).thenReturn(List.of(bidA, bidB, draftBid, unsent));
        rfq.setAward(new Rfq.AwardResult());
        Award won = new Award();
        won.setLines(List.of(
                new Award.Line("L1", null, null, null, "x", null, "szt.", BigDecimal.valueOf(400), "17.20", "6880.00", "17.50"),
                new Award.Line("L3", null, null, null, "x", null, "szt.", BigDecimal.valueOf(30), "149.00", "4470.00", null)));
        Award failed = new Award();
        failed.setStatus(Award.FAILED);
        failed.setLines(List.of(new Award.Line("L2", null, null, null, "x", null, "szt.", BigDecimal.TEN, "1", "10.00", "12.00")));
        saved.addAll(List.of(won, failed));

        Dto.BuyerRfqSummary summary = service.summary(BUYER);

        assertThat(summary.offers30d()).isEqualTo(1);
        assertThat(summary.avgOffersPerRfq()).isEqualTo(1.5);
        assertThat(summary.savingsVsTargetPct()).isEqualTo(-1.7); // 6 880 vs 7 000
        when(store.rfqsOfBuyer(BUYER)).thenReturn(List.of());
        assertThat(service.summary(BUYER)).isEqualTo(new Dto.BuyerRfqSummary(0, 0, 0));
    }

    @Test
    void listCandidatesAndAwardOrders() {
        when(store.rfqsOfBuyer(BUYER)).thenReturn(List.of(rfq));
        assertThat(service.list(BUYER)).extracting(Dto.BuyerRfq::id).containsExactly(rfq.getId().toString());
        assertThat(service.get(rfq).number()).isEqualTo(rfq.getNumber());

        UUID product = UUID.randomUUID();
        when(directory.sellers()).thenReturn(List.of(seller(A, "Agro-Pol", false), buyerCompany,
                new Company(C, null, null, null, null, false, true, true, false, null, null, null, null, false,
                        List.of(), null, null, null, null)));
        when(directory.allActiveOffers()).thenReturn(List.of(
                new Offer(UUID.randomUUID(), A, product, "A-1", "ACTIVE", null, null, 1, null),
                new Offer(UUID.randomUUID(), A, product, "A-2", "ACTIVE", null, null, 1, null),
                new Offer(UUID.randomUUID(), A, null, "A-3", "ACTIVE", null, null, 1, null)));
        List<Dto.RfqSellerCandidate> candidates = service.sellerCandidates(BUYER);
        assertThat(candidates).extracting(Dto.RfqSellerCandidate::id).containsExactly(A.toString(), C.toString());
        assertThat(candidates.getFirst().productIds()).containsExactly(product.toString());
        assertThat(candidates.getFirst().categories()).containsExactly("Opakowania");
        assertThat(candidates.get(1).city()).isEmpty();
        assertThat(candidates.get(1).reliability()).isEqualTo(70);

        service.award(user("BUY"), rfq.getId(), new Dto.AwardRfqPayload(null, List.of(plan("L1", A, 400, null)),
                "Total"));
        assertThat(service.awardOrders(BUYER, rfq.getId())).hasSize(1).first()
                .satisfies(o -> assertThat(o.status()).isEqualTo("SUBMITTED"));
    }

    @Test
    void unitCostFromTheOfferElse85PercentOfThePrice() {
        Bid.Line line = new Bid.Line();
        line.setOfferId("not-a-uuid");
        line.setUnitPrice("10.00");
        assertThat(BuyerRfqService.unitCost(line, Map.of())).isEqualTo("8.500");
        UUID id = UUID.randomUUID();
        line.setOfferId(id.toString());
        assertThat(BuyerRfqService.unitCost(line, Map.of(id, new Offer(id, A, null, "S", "ACTIVE", null, null, 1, null))))
                .isEqualTo("8.500");
        assertThat(BuyerRfqService.unitCost(line, Map.of(id, new Offer(id, A, null, "S", "ACTIVE", null,
                new BigDecimal("7.1"), 1, null)))).isEqualTo("7.100");
        assertThat(BuyerRfqService.newestFirst().compare(rfq, closedRfq(true))).isZero();
    }

    @Test
    void legacyOrBlankProjectedLocationIsNotADeliveryLocation() {
        when(locations.defaultLocationId(BUYER)).thenReturn(Optional.empty());
        for (String bad : new String[]{null, " ", BuyerRfqService.LEGACY_LOCATION}) {
            when(directory.companyOrUnknown(BUYER)).thenReturn(new Company(BUYER, "B", "B", "", null, true, false,
                    true, false, null, null, null, null, true, List.of(), bad, null, null, null));
            assertCode(() -> service.defaultLocation(BUYER), "RFQ_DELIVERY_LOCATION_MISSING");
        }
        rfq.setDeliveryLocationId(" ");
        assertCode(() -> service.award(user("BUY"), rfq.getId(), new Dto.AwardRfqPayload(null,
                List.of(plan("L1", A, 400, null)), "Total")), "RFQ_DELIVERY_LOCATION_MISSING");
        rfq.setDeliveryLocationId("20000000-0000-0000-0000-000000000099");
        service.award(user("BUY"), rfq.getId(), new Dto.AwardRfqPayload(null, List.of(plan("L1", A, 400, null)),
                "Total"));
        assertThat(rfq.getDeliveryLocationId()).isEqualTo("20000000-0000-0000-0000-000000000099");
    }
}
