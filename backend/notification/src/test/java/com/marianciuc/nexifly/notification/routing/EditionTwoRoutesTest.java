package com.marianciuc.nexifly.notification.routing;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.notification.config.NotificationProperties;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * T-NOT-03: edition-2 rows of the matrix (note 12 §2) → recipients (company + roles, incl. the platform roles
 * FINANCE_OFFICER and VERIFICATION_OFFICER), type, category, e-mail flag / digest and template. Payloads use the field
 * names of {@code docs/contracts/events/schemas/*.schema.json}.
 */
class EditionTwoRoutesTest {

    static final UUID PLATFORM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final UUID BUYER = UUID.fromString("00000000-0000-0000-0000-000000000010");
    static final UUID SELLER = UUID.fromString("00000000-0000-0000-0000-000000000020");
    static final UUID SELLER_2 = UUID.fromString("00000000-0000-0000-0000-000000000021");
    static final UUID TRIP = UUID.fromString("40000000-0000-0000-0000-000000000001");
    static final UUID SHIPMENT = UUID.fromString("50000000-0000-0000-0000-000000000001");

    private final JsonMapper json = JsonMapper.builder().build();
    private final NotificationProperties props = new NotificationProperties(null, null, true, null, PLATFORM);
    private final NotificationRouter router = new NotificationRouter(props);

    private DomainEvent event(String topic, String type, String payload) {
        return new DomainEvent(UUID.randomUUID(), topic, type, SELLER, json.readTree(payload));
    }

    private static NotificationIntent only(List<NotificationIntent> out) {
        assertThat(out).hasSize(1);
        return out.getFirst();
    }

    @Nested
    class Rfq {

        @Test
        void publishedInvitesTheInvitedSellersByEmailButNeverTheBuyer() {
            List<NotificationIntent> out = router.route(event("rfq-events", "RfqPublished", """
                    {"rfqId":"%s","rfqNumber":"ZO/2026/11/0018","buyerCompanyId":"%s","title":"Folia stretch",
                     "deadline":"2026-12-01T10:00:00Z","visibility":"INVITED","public":false,
                     "invitedSellerIds":["%s","%s","%s"],"categories":[],"lines":[]}
                    """.formatted(UUID.randomUUID(), BUYER, SELLER, SELLER_2, BUYER)));
            assertThat(out).extracting(NotificationIntent::companyId).containsExactly(SELLER, SELLER_2);
            assertThat(out).allSatisfy(i -> {
                assertThat(i.roles()).containsExactlyInAnyOrder("SALES_MANAGER", "COMPANY_ADMIN");
                assertThat(i.type()).isEqualTo("RFQ");
                assertThat(i.category()).isEqualTo("rfq");
                assertThat(i.email()).isTrue();
                assertThat(i.template()).isEqualTo("rfq-invitation");
                assertThat(i.title()).isEqualTo("Zaproszenie do zapytania ZO/2026/11/0018");
                assertThat(i.message()).contains("Folia stretch", "01.12.2026 11:00");
                assertThat(i.href()).startsWith("/supplier/bids/board/");
            });
        }

        @Test
        void publicTenderWithoutInvitationsGoesToEverySeller() {
            NotificationIntent i = only(router.route(event("rfq-events", "RfqPublished", """
                    {"rfqId":"%s","rfqNumber":"ZO/1","buyerCompanyId":"%s","title":"T","deadline":"2026-12-01T10:00:00Z",
                     "visibility":"PUBLIC","public":true,"invitedSellerIds":[]}""".formatted(UUID.randomUUID(), BUYER))));
            assertThat(i.companyId()).isEqualTo(NotificationIntent.ANY_COMPANY);
            assertThat(i.roles()).containsExactly("SALES_MANAGER");
        }

        @Test
        void categoryTenderWithoutInvitationsNotifiesNobody() {
            assertThat(router.route(event("rfq-events", "RfqPublished", """
                    {"rfqId":"%s","rfqNumber":"ZO/1","buyerCompanyId":"%s","visibility":"CATEGORIES","public":false,
                     "invitedSellerIds":[]}""".formatted(UUID.randomUUID(), BUYER)))).isEmpty();
        }

        @Test
        void categoryTenderInvitesTheMatchedSellersOnceAndNeverTheBuyer() {
            List<NotificationIntent> out = router.route(event("rfq-events", "RfqPublished", """
                    {"rfqId":"%s","rfqNumber":"ZO/2","buyerCompanyId":"%s","visibility":"CATEGORIES","public":false,
                     "invitedSellerIds":["%s"],"matchedSellerIds":["%s","%s","%s"]}"""
                    .formatted(UUID.randomUUID(), BUYER, SELLER, SELLER, SELLER_2, BUYER)));
            assertThat(out).extracting(NotificationIntent::companyId).containsExactly(SELLER, SELLER_2);
            assertThat(out).allSatisfy(i -> assertThat(i.template()).isEqualTo("rfq-invitation"));
        }

        @Test
        void bidSubmittedTellsTheBuyerInAppOnlyAndKnowsRevisions() {
            String tpl = """
                    {"rfqId":"%s","rfqNumber":"ZO/7","buyerCompanyId":"%s","bidId":"%s","sellerCompanyId":"%s",
                     "revision":%d,"linesCovered":3,"goodsNet":{"amount":"9896.00","currency":"PLN"}}""";
            NotificationIntent first = only(router.route(event("rfq-events", "BidSubmitted",
                    tpl.formatted(UUID.randomUUID(), BUYER, UUID.randomUUID(), SELLER, 1))));
            assertThat(first.companyId()).isEqualTo(BUYER);
            assertThat(first.roles()).containsExactlyInAnyOrder("PURCHASER", "COMPANY_ADMIN");
            assertThat(first.email()).isFalse();
            assertThat(first.template()).isEqualTo("bid-received");
            assertThat(first.textKey()).isEqualTo("bid-received.new");
            assertThat(first.title() + first.message()).doesNotContain("9896");

            NotificationIntent revised = only(router.route(event("rfq-events", "BidSubmitted",
                    tpl.formatted(UUID.randomUUID(), BUYER, UUID.randomUUID(), SELLER, 2))));
            assertThat(revised.textKey()).isEqualTo("bid-received.revised");
            assertThat(revised.message()).contains("wersję 2");
        }

        @Test
        void awardGoesToTheWinnerByEmail() {
            NotificationIntent i = only(router.route(event("rfq-events", "RfqAwarded", """
                    {"rfqId":"%s","rfqNumber":"ZO/9","buyerCompanyId":"%s","awardId":"%s","sellerCompanyId":"%s",
                     "goodsNet":{"amount":"100.00","currency":"PLN"}}""".formatted(UUID.randomUUID(), BUYER,
                    UUID.randomUUID(), SELLER))));
            assertThat(i.companyId()).isEqualTo(SELLER);
            assertThat(i.email()).isTrue();
            assertThat(i.template()).isEqualTo("rfq-result");
            assertThat(i.title()).contains("ZO/9");
        }

        @Test
        void awardAlsoTellsTheBiddersThatWonNothing() {
            UUID loser = UUID.fromString("00000000-0000-0000-0000-000000000022");
            List<NotificationIntent> out = router.route(event("rfq-events", "RfqAwarded", """
                    {"rfqId":"%s","rfqNumber":"ZO/9","buyerCompanyId":"%s","awardId":"%s","sellerCompanyId":"%s",
                     "notAwardedSellerIds":["%s","%s","%s"]}""".formatted(UUID.randomUUID(), BUYER, UUID.randomUUID(),
                    SELLER, SELLER_2, loser, SELLER)));
            assertThat(out).extracting(NotificationIntent::companyId).containsExactly(SELLER, SELLER_2, loser);
            assertThat(out).extracting(NotificationIntent::textKey)
                    .containsExactly("rfq-result.won", "rfq-result.lost", "rfq-result.lost");
            NotificationIntent lost = out.get(1);
            assertThat(lost.roles()).containsExactlyInAnyOrder("SALES_MANAGER", "COMPANY_ADMIN");
            assertThat(lost.email()).isTrue();
            assertThat(lost.template()).isEqualTo("rfq-result");
            assertThat(lost.title()).isEqualTo("Zapytanie ZO/9: zamówienie przyznano innemu sprzedawcy");
        }

        @Test
        void counterOfferSentGoesToTheSellersSalesManagerWithTheDeadline() {
            UUID counter = UUID.randomUUID();
            NotificationIntent i = only(router.route(event("rfq-events", "CounterOfferSent", """
                    {"rfqId":"%s","rfqNumber":"ZO/9","buyerCompanyId":"%s","counterId":"%s","bidId":"%s",
                     "sellerCompanyId":"%s","expiresAt":"2026-11-29T09:00:00Z","lines":[]}"""
                    .formatted(UUID.randomUUID(), BUYER, counter, UUID.randomUUID(), SELLER))));
            assertThat(i.companyId()).isEqualTo(SELLER);
            assertThat(i.roles()).containsExactly("SALES_MANAGER");
            assertThat(i.email()).isTrue();
            assertThat(i.template()).isEqualTo("rfq-counter");
            assertThat(i.message()).contains("29.11.2026 10:00");
            assertThat(i.href()).isEqualTo("/supplier/bids/counter/" + counter);
        }

        @Test
        void counterOfferAnsweredTellsTheBuyerPerDecision() {
            String tpl = """
                    {"rfqId":"%s","rfqNumber":"ZO/9","buyerCompanyId":"%s","counterId":"%s","bidId":"%s",
                     "sellerCompanyId":"%s","decision":"%s"}""";
            NotificationIntent expired = only(router.route(event("rfq-events", "CounterOfferAnswered",
                    tpl.formatted(UUID.randomUUID(), BUYER, UUID.randomUUID(), UUID.randomUUID(), SELLER, "EXPIRED"))));
            assertThat(expired.companyId()).isEqualTo(BUYER);
            assertThat(expired.email()).isFalse();
            assertThat(expired.textKey()).isEqualTo("rfq-counter-answer.expired");
            assertThat(expired.href()).endsWith("/compare");
            assertThat(router.route(event("rfq-events", "CounterOfferAnswered",
                    tpl.formatted(UUID.randomUUID(), BUYER, UUID.randomUUID(), UUID.randomUUID(), SELLER, "MAYBE"))))
                    .isEmpty();
        }

        @Test
        void bidWithdrawnIsNotNotificationWorthy() {
            assertThat(router.route(event("rfq-events", "BidWithdrawn", """
                    {"rfqId":"%s","buyerCompanyId":"%s","sellerCompanyId":"%s"}""".formatted(UUID.randomUUID(), BUYER,
                    SELLER)))).isEmpty();
        }
    }

    @Nested
    class Users {

        @Test
        void companyVerifiedTellsTheCompanyAdminByEmail() {
            NotificationIntent i = only(router.route(event("user-events", "CompanyVerified", """
                    {"companyId":"%s","name":"AGRO-POL S.A.","capabilities":["SELL"],"kybTier":"LOW",
                     "verifiedAt":"2026-11-26T10:00:00Z"}""".formatted(SELLER))));
            assertThat(i.companyId()).isEqualTo(SELLER);
            assertThat(i.roles()).containsExactly("COMPANY_ADMIN");
            assertThat(i.category()).isEqualTo("risk");
            assertThat(i.email()).isTrue();
            assertThat(i.template()).isEqualTo("company-status");
            assertThat(i.message()).contains("AGRO-POL S.A.");
        }

        @Test
        void companyBlockedIsAnAlertWithAReadableReason() {
            NotificationIntent i = only(router.route(event("user-events", "CompanyBlocked", """
                    {"companyId":"%s","name":"AGRO-POL S.A.","reason":"REVERIFICATION_MISSED"}""".formatted(SELLER))));
            assertThat(i.type()).isEqualTo("ALERT");
            assertThat(i.message()).contains("brak ponownej weryfikacji w terminie");
            assertThat(i.params()).containsEntry("reason", "@reason.blocked.REVERIFICATION_MISSED");

            NotificationIntent unknown = only(router.route(event("user-events", "CompanyBlocked", """
                    {"companyId":"%s","name":"X","reason":"SOMETHING_NEW"}""".formatted(SELLER))));
            assertThat(unknown.message()).contains("decyzja platformy");
        }

        @Test
        void verificationCheckedGoesToAllVerificationOfficersOfThePlatform() {
            UUID caseId = UUID.randomUUID();
            NotificationIntent i = only(router.route(event("user-events", "CompanyVerificationChecked", """
                    {"companyId":"%s","caseId":"%s","kind":"INITIAL","points":20,"kybTier":"MEDIUM","flags":[],
                     "checksStatus":"PARTIAL"}""".formatted(SELLER, caseId))));
            assertThat(i.companyId()).isEqualTo(PLATFORM);
            assertThat(i.roles()).containsExactly("VERIFICATION_OFFICER");
            assertThat(i.email()).isFalse();
            assertThat(i.textKey()).isEqualTo("kyb-review.partial");
            assertThat(i.title()).contains("MEDIUM");
            assertThat(i.href()).isEqualTo("/admin/verification/" + caseId);
        }

        @Test
        void reverificationMailsNowAndRemindsSevenAndOneDayBeforeTheDueDate() {
            NotificationIntent i = only(router.route(event("user-events", "CompanyReverificationRequired", """
                    {"companyId":"%s","reason":"REGISTRY_CHANGE","dueAt":"2026-12-11T10:00:00Z",
                     "changes":["VAT_STATUS Czynny → Zwolniony"]}""".formatted(SELLER))));
            assertThat(i.companyId()).isEqualTo(SELLER);
            assertThat(i.roles()).containsExactly("COMPANY_ADMIN");
            assertThat(i.email()).isTrue();
            assertThat(i.template()).isEqualTo("kyb-reverify");
            assertThat(i.remindAt()).containsExactly(Instant.parse("2026-12-04T10:00:00Z"),
                    Instant.parse("2026-12-10T10:00:00Z"));
            assertThat(i.message()).contains("zmiana danych w rejestrze", "11.12.2026");
        }

        @Test
        void userEventsOfTheProjectionAndUnblockingAreNotRouted() {
            assertThat(router.route(event("user-events", "UserInvited", """
                    {"userId":"%s","companyId":"%s","email":"a@b.pl","roles":["PURCHASER"],"active":true}"""
                    .formatted(UUID.randomUUID(), BUYER)))).isEmpty();
            assertThat(router.route(event("user-events", "CompanyUnblocked", """
                    {"companyId":"%s","name":"X"}""".formatted(BUYER)))).isEmpty();
            assertThat(router.route(event("user-events", "CompanyRegistered", """
                    {"companyId":"%s","name":"X"}""".formatted(BUYER)))).isEmpty();
        }
    }

    @Nested
    class Integration {

        @Test
        void completedImportIsInAppOnlyUnlessRowsFailed() {
            String tpl = """
                    {"jobId":"42","companyId":"%s","type":"PRICE","rowsOk":10,"rowsFailed":%d}""";
            NotificationIntent ok = only(router.route(event("integration-events", "ImportJobCompleted",
                    tpl.formatted(SELLER, 0))));
            assertThat(ok.roles()).containsExactly("COMPANY_ADMIN");
            assertThat(ok.email()).isFalse();
            assertThat(ok.type()).isEqualTo("ORDER");
            assertThat(ok.href()).isEqualTo("/company/integrations/imports/42");

            NotificationIntent partial = only(router.route(event("integration-events", "ImportJobCompleted",
                    tpl.formatted(SELLER, 2))));
            assertThat(partial.email()).isTrue();
            assertThat(partial.type()).isEqualTo("ALERT");
            assertThat(partial.message()).contains("z błędami: 2");
        }

        @Test
        void failedImportAndFailedWebhookMailTheCompanyAdmin() {
            NotificationIntent failed = only(router.route(event("integration-events", "ImportJobFailed", """
                    {"jobId":"43","companyId":"%s","reasonCode":"IMPORT_CONTENT_MISSING","details":null}"""
                    .formatted(SELLER))));
            assertThat(failed.email()).isTrue();
            assertThat(failed.template()).isEqualTo("integration-status");
            assertThat(failed.message()).contains("IMPORT_CONTENT_MISSING");

            UUID sub = UUID.randomUUID();
            NotificationIntent webhook = only(router.route(event("integration-events", "OutboundDeliveryFailed", """
                    {"subscriptionId":"%s","companyId":"%s","eventId":"%s","attempts":5,"lastStatus":503}"""
                    .formatted(sub, SELLER, UUID.randomUUID()))));
            assertThat(webhook.email()).isTrue();
            assertThat(webhook.message()).contains("5 próbach (HTTP 503)");
            assertThat(webhook.href()).isEqualTo("/company/integrations/webhooks/" + sub + "/log");
        }

        @Test
        void registryCheckCompletedIsForUsersOnly() {
            assertThat(router.route(event("integration-events", "RegistryCheckCompleted", """
                    {"checkId":"%s","companyId":"%s","status":"COMPLETED"}""".formatted(UUID.randomUUID(), SELLER))))
                    .isEmpty();
        }
    }

    @Nested
    class Inventory {

        @Test
        void lowStockGoesToTheWarehouseAndTheSettingsRolesAsAnHourlyDigest() {
            NotificationIntent i = only(router.route(event("inventory-events", "StockLevelLow", """
                    {"productId":"%s","offerId":"%s","sku":"FS-23-500","warehouseId":"%s","available":4,
                     "reorderPoint":10,"sellerCompanyId":"%s","notify":["WSV","OWN","???"]}"""
                    .formatted(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), SELLER))));
            assertThat(i.companyId()).isEqualTo(SELLER);
            assertThat(i.roles()).containsExactlyInAnyOrder("WAREHOUSE_OPERATOR", "WAREHOUSE_SUPERVISOR",
                    "COMPANY_ADMIN");
            assertThat(i.type()).isEqualTo("STOCK");
            assertThat(i.email()).isTrue();
            assertThat(i.digest()).isEqualTo(NotificationIntent.HOURLY);
            assertThat(i.template()).isEqualTo("low-stock");
            assertThat(i.title()).isEqualTo("Niski stan: FS-23-500");
            assertThat(i.message()).contains("4", "10");
        }

        @Test
        void stockDocumentsGoToSupervisorAndFinanceInAppOnly() {
            UUID doc = UUID.randomUUID();
            NotificationIntent pz = only(router.route(event("inventory-events", "GoodsReceiptPosted", """
                    {"documentId":"%s","number":"PZ/2026/11/0004","warehouseId":"%s","ownerCompanyId":"%s",
                     "postedAt":"2026-11-26T10:00:00Z","lines":[],"totalValueNet":"1000.00"}"""
                    .formatted(doc, UUID.randomUUID(), SELLER_2))));
            assertThat(pz.companyId()).isEqualTo(SELLER_2);
            assertThat(pz.roles()).containsExactlyInAnyOrder("WAREHOUSE_SUPERVISOR", "COMPANY_FINANCE");
            assertThat(pz.email()).isFalse();
            assertThat(pz.template()).isEqualTo("stock-document");
            assertThat(pz.href()).isEqualTo("/supplier/inventory/documents/" + doc);
            assertThat(pz.title() + pz.message()).doesNotContain("1000");

            NotificationIntent pzk = only(router.route(event("inventory-events", "CostAdjusted", """
                    {"documentId":"%s","number":"PZK/2026/11/0001","refDocNo":"PZ/2026/11/0004","offerId":"%s",
                     "consumedQty":3,"deltaUnitCostNet":"0.50","cogsAdjustmentNet":"1.50","orderShares":[]}"""
                    .formatted(UUID.randomUUID(), UUID.randomUUID()))));
            assertThat(pzk.companyId()).as("no company in the payload: envelope tenant").isEqualTo(SELLER);
            assertThat(pzk.message()).contains("PZ/2026/11/0004", "3");
        }

        @Test
        void batchRecallReachesTheSellerAndTheAdminOfEveryAffectedBuyer() {
            UUID batch = UUID.randomUUID();
            List<NotificationIntent> out = router.route(event("inventory-events", "BatchRecalled", """
                    {"stockItemId":"%1$s","batchId":"%1$s","batchNumber":"L-2412-A","offerId":"%2$s",
                     "sellerCompanyId":"%3$s","warehouseId":"%2$s","reason":"Zanieczyszczenie","recalledAt":"2026-11-28T10:00:00Z",
                     "recalledBatchIds":["%1$s"],"affectedOrders":["%2$s","%4$s"],"affectedOrderNumbers":["ZAM/1","ZAM/2"],
                     "affectedBuyerCompanyIds":["%5$s","%3$s"]}""".formatted(batch, UUID.randomUUID(), SELLER,
                    UUID.randomUUID(), BUYER)));
            assertThat(out).hasSize(2);
            NotificationIntent seller = out.getFirst();
            assertThat(seller.companyId()).isEqualTo(SELLER);
            assertThat(seller.roles()).contains("SALES_MANAGER", "COMPANY_ADMIN", "WAREHOUSE_SUPERVISOR");
            assertThat(seller.href()).isEqualTo("/supplier/inventory/batches/" + batch);
            assertThat(seller.title()).contains("L-2412-A");
            assertThat(seller.message()).contains("Zanieczyszczenie", "2");
            assertThat(seller.email()).isTrue();
            NotificationIntent buyer = out.get(1);
            assertThat(buyer.companyId()).isEqualTo(BUYER);
            assertThat(buyer.roles()).containsExactly("COMPANY_ADMIN");
            assertThat(buyer.template()).isEqualTo("batch-recall");
            assertThat(buyer.title()).contains("L-2412-A");
            assertThat(buyer.message()).contains("Zanieczyszczenie");
        }

        @Test
        void rebalanceProposalIsADailyDigestForTheSupervisor() {
            NotificationIntent i = only(router.route(event("inventory-events", "RebalanceProposed", """
                    {"proposalId":"%s","ownerCompanyId":"%s","offerId":"%s","fromWarehouseId":"%s",
                     "toWarehouseId":"%s","qty":24,"benefitNet":"12.00","transferPriceNet":"4.00",
                     "validUntil":"2026-11-30T10:00:00Z"}""".formatted(UUID.randomUUID(), SELLER, UUID.randomUUID(),
                    UUID.randomUUID(), UUID.randomUUID()))));
            assertThat(i.roles()).containsExactly("WAREHOUSE_SUPERVISOR");
            assertThat(i.digest()).isEqualTo(NotificationIntent.DAILY);
            assertThat(i.href()).isEqualTo("/supplier/inventory/rebalance");
            assertThat(i.title()).contains("24");
        }

        @Test
        void moderatorDecisionsReachTheProposersSalesManagerButAutomaticOnesDoNot() {
            String tpl = """
                    {"proposalId":"%s","proposerCompanyId":"%s","decision":"%s","reason":"DUPLICATE",
                     "comment":"Duplikat karty"}""";
            NotificationIntent rejected = only(router.route(event("inventory-events", "ProductProposalDecided",
                    tpl.formatted(UUID.randomUUID(), SELLER, "REJECTED"))));
            assertThat(rejected.companyId()).isEqualTo(SELLER);
            assertThat(rejected.roles()).containsExactly("SALES_MANAGER");
            assertThat(rejected.email()).isTrue();
            assertThat(rejected.template()).isEqualTo("catalog-proposal");
            assertThat(rejected.message()).contains("Duplikat karty");
            assertThat(router.route(event("inventory-events", "ProductProposalDecided",
                    tpl.formatted(UUID.randomUUID(), SELLER, "AUTO_LINKED")))).isEmpty();
        }

        @Test
        void mergeNotifiesTheSellersOfMovedOffersWhenTheProducerSendsThem() {
            String base = """
                    {"fromId":"%s","toId":"%s","offerMoves":[%s]}""";
            assertThat(router.route(event("inventory-events", "MasterProductMerged", base.formatted(UUID.randomUUID(),
                    UUID.randomUUID(), "{\"offerId\":\"" + UUID.randomUUID() + "\"}")))).isEmpty();
            List<NotificationIntent> out = router.route(event("inventory-events", "MasterProductMerged",
                    base.formatted(UUID.randomUUID(), UUID.randomUUID(),
                            "{\"offerId\":\"%s\",\"sellerCompanyId\":\"%s\"},{\"offerId\":\"%s\",\"sellerCompanyId\":\"%s\"}"
                                    .formatted(UUID.randomUUID(), SELLER, UUID.randomUUID(), SELLER))));
            assertThat(out).singleElement().satisfies(i -> {
                assertThat(i.companyId()).isEqualTo(SELLER);
                assertThat(i.email()).isFalse();
                assertThat(i.template()).isEqualTo("catalog-merged");
            });
        }

        @Test
        void sagaRepliesAndCatalogUpsertsAreNotNotifications() {
            for (String type : List.of("StockReserved", "OfferUpserted", "MasterProductUpserted", "StockReceived",
                    "WarehouseUpserted", "ShipmentReady")) {
                assertThat(router.route(event("inventory-events", type, """
                        {"sellerCompanyId":"%s","ownerCompanyId":"%s"}""".formatted(SELLER, SELLER)))).isEmpty();
            }
        }
    }

    @Nested
    class OrdersAndAnalytics {

        @Test
        void riskReviewRequestGoesToEveryFinanceOfficerWithoutAmounts() {
            UUID review = UUID.randomUUID();
            NotificationIntent i = only(router.route(event("order-events", "OrderRiskReviewRequested", """
                    {"orderId":"%s","orderNumber":"ZAM/2026/11/0150","buyerCompanyId":"%s","sellerCompanyId":"%s",
                     "reviewId":"%s","tier":"D","rules":["R1","R4"],"amountGross":{"amount":"48000.00","currency":"PLN"}}"""
                    .formatted(UUID.randomUUID(), BUYER, SELLER, review))));
            assertThat(i.companyId()).isEqualTo(PLATFORM);
            assertThat(i.roles()).containsExactly("FINANCE_OFFICER");
            assertThat(i.type()).isEqualTo("ALERT");
            assertThat(i.email()).isTrue();
            assertThat(i.template()).isEqualTo("risk-review");
            assertThat(i.message()).contains("R1, R4", "D").doesNotContain("48000");
            assertThat(i.href()).isEqualTo("/admin/risk/reviews/" + review);
        }

        @Test
        void riskDecisionTellsTheBuyer() {
            String tpl = """
                    {"orderId":"%s","orderNumber":"ZAM/9","buyerCompanyId":"%s","sellerCompanyId":"%s","reviewId":"%s",
                     "decision":"%s","decidedBy":"SYSTEM"}""";
            NotificationIntent rejected = only(router.route(event("order-events", "OrderRiskReviewDecided",
                    tpl.formatted(UUID.randomUUID(), BUYER, SELLER, UUID.randomUUID(), "REJECT"))));
            assertThat(rejected.companyId()).isEqualTo(BUYER);
            assertThat(rejected.roles()).containsExactlyInAnyOrder("PURCHASER", "COMPANY_ADMIN");
            assertThat(rejected.type()).isEqualTo("ALERT");
            assertThat(rejected.email()).isTrue();
            assertThat(rejected.title()).isEqualTo("Zamówienie ZAM/9 odrzucone");
            NotificationIntent approved = only(router.route(event("order-events", "OrderRiskReviewDecided",
                    tpl.formatted(UUID.randomUUID(), BUYER, SELLER, UUID.randomUUID(), "APPROVE"))));
            assertThat(approved.type()).isEqualTo("ORDER");
        }

        @Test
        void lowAndExcludedReliabilityBadgesTellTheSellersAdmin() {
            String tpl = """
                    {"companyId":"%s","score":%s,"badge":"%s","factors":{},"orders90d":12,
                     "computedAt":"2026-11-26T10:00:00Z"}""";
            NotificationIntent low = only(router.route(event("analytics-events", "SellerReliabilityScored",
                    tpl.formatted(SELLER, "55.4", "LOW"))));
            assertThat(low.companyId()).isEqualTo(SELLER);
            assertThat(low.roles()).containsExactly("COMPANY_ADMIN");
            assertThat(low.email()).isTrue();
            assertThat(low.textKey()).isEqualTo("seller-reliability.low");
            assertThat(low.message()).contains("55/100");
            NotificationIntent excluded = only(router.route(event("analytics-events", "SellerReliabilityScored",
                    tpl.formatted(SELLER, "31", "EXCLUDED"))));
            assertThat(excluded.textKey()).isEqualTo("seller-reliability.excluded");
            assertThat(router.route(event("analytics-events", "SellerReliabilityScored",
                    tpl.formatted(SELLER, "75", "OK")))).isEmpty();
            assertThat(router.route(event("analytics-events", "CompanyRiskScored", """
                    {"companyId":"%s","score":40,"tier":"C"}""".formatted(SELLER)))).isEmpty();
        }

        @Test
        void legacyReliabilityFlagsAreUnderstood() {
            NotificationIntent i = only(router.route(event("analytics-events", "SellerReliabilityScored", """
                    {"companyId":"%s","score":null,"lowReliability":true,"excludedFromRanking":true}"""
                    .formatted(SELLER))));
            assertThat(i.textKey()).isEqualTo("seller-reliability.excluded");
            assertThat(i.message()).contains("—/100");
        }
    }

    @Nested
    class TransportDocuments {

        final ShipmentPartyLookup lookup = new ShipmentPartyLookup() {
            @Override
            public Optional<Parties> byShipment(UUID shipmentId) {
                return SHIPMENT.equals(shipmentId)
                        ? Optional.of(new Parties(SHIPMENT, "DST/2026/11/0087", BUYER, SELLER)) : Optional.empty();
            }

            @Override
            public List<Parties> byTrip(UUID tripId) {
                return TRIP.equals(tripId) ? List.of(new Parties(SHIPMENT, "DST/2026/11/0087", BUYER, SELLER),
                        new Parties(UUID.randomUUID(), "DST/2026/11/0088", BUYER, SELLER_2)) : List.of();
            }
        };
        final NotificationRouter withLookup = new NotificationRouter(props, new NotificationTemplates(), lookup);

        private DomainEvent doc(String kind, UUID shipment) {
            return event("logistics-events", "TransportDocumentIssued", """
                    {"documentId":"%s","number":"%s/2026/11/0001","kind":"%s","tripId":"%s","tripNumber":"KRS/0007",
                     "stop":1,"shipmentId":%s}""".formatted(UUID.randomUUID(), kind, kind, TRIP,
                    shipment == null ? "null" : "\"" + shipment + "\""));
        }

        @Test
        void wzGoesToTheSenderOnly() {
            NotificationIntent i = only(withLookup.route(doc("WZ", SHIPMENT)));
            assertThat(i.companyId()).isEqualTo(SELLER);
            assertThat(i.type()).isEqualTo("LOGISTICS");
            assertThat(i.email()).isFalse();
            assertThat(i.template()).isEqualTo("transport-document");
            assertThat(i.title()).isEqualTo("Dokument WZ WZ/2026/11/0001");
            assertThat(i.message()).contains("KRS/0007", "DST/2026/11/0087");
        }

        @Test
        void podGoesToBothParties() {
            assertThat(withLookup.route(doc("POD", SHIPMENT))).extracting(NotificationIntent::companyId)
                    .containsExactly(SELLER, BUYER);
        }

        @Test
        void tripDocumentsGoToAllSendersAndTheCmrAlsoToTheReceivers() {
            assertThat(withLookup.route(doc("LOAD_PLAN", null))).extracting(NotificationIntent::companyId)
                    .containsExactly(SELLER, SELLER_2);
            assertThat(withLookup.route(doc("CMR", null))).extracting(NotificationIntent::companyId)
                    .containsExactly(SELLER, BUYER, SELLER_2);
        }

        @Test
        void partiesNamedByTheEventWinOverTheProjection() {
            UUID buyer2 = UUID.fromString("00000000-0000-0000-0000-000000000011");
            DomainEvent cmr = event("logistics-events", "TransportDocumentIssued", """
                    {"documentId":"%s","number":"CMR/2026/11/0002","kind":"CMR","tripId":"%s","tripNumber":"KRS/0008",
                     "stop":null,"shipmentId":null,"shipmentNumber":null,"sellerCompanyIds":["%s"],
                     "buyerCompanyIds":["%s"]}""".formatted(UUID.randomUUID(), UUID.randomUUID(), SELLER_2, buyer2));
            // the router without a projection: the event is self-contained
            List<NotificationIntent> out = router.route(cmr);
            assertThat(out).extracting(NotificationIntent::companyId).containsExactly(SELLER_2, buyer2);
            assertThat(out.get(1).roles()).containsExactly("PURCHASER");
            assertThat(out.get(1).href()).isEqualTo("/buyer/orders");

            DomainEvent wz = event("logistics-events", "TransportDocumentIssued", """
                    {"documentId":"%s","number":"WZ/2026/11/0003","kind":"WZ","tripId":"%s","tripNumber":"KRS/0008",
                     "stop":1,"shipmentId":"%s","shipmentNumber":"DST/2026/11/0099","sellerCompanyIds":["%s"],
                     "buyerCompanyIds":["%s"]}""".formatted(UUID.randomUUID(), TRIP, SHIPMENT, SELLER_2, buyer2));
            NotificationIntent i = only(withLookup.route(wz));
            assertThat(i.companyId()).isEqualTo(SELLER_2);
            assertThat(i.message()).contains("DST/2026/11/0099");

            assertThat(router.route(event("logistics-events", "TransportDocumentIssued", """
                    {"documentId":"%s","number":"LP/1","kind":"LOAD_PLAN","tripId":"%s","sellerCompanyIds":[],
                     "buyerCompanyIds":[]}""".formatted(UUID.randomUUID(), TRIP)))).as("named, but empty").isEmpty();
        }

        @Test
        void unknownShipmentOrKindNotifiesNobody() {
            assertThat(withLookup.route(doc("WZ", UUID.randomUUID()))).isEmpty();
            assertThat(withLookup.route(doc("INVOICE", SHIPMENT))).isEmpty();
            assertThat(router.route(doc("POD", SHIPMENT))).as("no projection").isEmpty();
        }
    }
}
