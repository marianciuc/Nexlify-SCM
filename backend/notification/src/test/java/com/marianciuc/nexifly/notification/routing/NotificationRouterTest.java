package com.marianciuc.nexifly.notification.routing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.notification.config.NotificationProperties;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** T-NOT-01: matrix of note 12 §2 → recipients (company + roles), category and e-mail flag. */
class NotificationRouterTest {

    static final UUID PLATFORM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final UUID BUYER = UUID.fromString("00000000-0000-0000-0000-000000000010");
    static final UUID SELLER = UUID.fromString("00000000-0000-0000-0000-000000000020");

    private final JsonMapper json = JsonMapper.builder().build();
    private final NotificationRouter router = new NotificationRouter(
            new NotificationProperties(null, null, true, null, PLATFORM));

    private DomainEvent event(String topic, String type, String payload) {
        return new DomainEvent(UUID.randomUUID(), topic, type, SELLER, json.readTree(payload));
    }

    @Test
    void orderSubmittedGoesToSellerSalesAndWarehouseWithEmail() {
        List<NotificationIntent> out = router.route(event("order-events", "OrderSubmitted", """
                {"orderId":"%s","orderNumber":"ZAM/2026/11/0142","buyerCompanyId":"%s","sellerCompanyId":"%s"}
                """.formatted(UUID.randomUUID(), BUYER, SELLER)));
        assertThat(out).singleElement().satisfies(i -> {
            assertThat(i.companyId()).isEqualTo(SELLER);
            assertThat(i.roles()).containsExactlyInAnyOrder("SALES_MANAGER", "WAREHOUSE_OPERATOR");
            assertThat(i.type()).isEqualTo("ORDER");
            assertThat(i.category()).isEqualTo("orders");
            assertThat(i.email()).isTrue();
            assertThat(i.title()).contains("ZAM/2026/11/0142");
            assertThat(i.href()).isEqualTo("/supplier/orders");
        });
    }

    @Test
    void statusChangeNotifiesBothSidesAndMailsOnlyDelivered() {
        String tpl = """
                {"orderId":"%s","orderNumber":"ZAM/1","from":"%s","to":"%s","buyerCompanyId":"%s","sellerCompanyId":"%s"}""";
        List<NotificationIntent> delivered = router.route(event("order-events", "OrderStatusChanged",
                tpl.formatted(UUID.randomUUID(), "SHIPPED", "DELIVERED", BUYER, SELLER)));
        assertThat(delivered).extracting(NotificationIntent::companyId).containsExactly(BUYER, SELLER);
        assertThat(delivered).allMatch(NotificationIntent::email);

        List<NotificationIntent> reserved = router.route(event("order-events", "OrderStatusChanged",
                tpl.formatted(UUID.randomUUID(), "SUBMITTED", "RESERVED", BUYER, SELLER)));
        assertThat(reserved).hasSize(2).noneMatch(NotificationIntent::email);

        assertThat(router.route(event("order-events", "OrderStatusChanged",
                tpl.formatted(UUID.randomUUID(), "RESERVED", "AWAITING_PAYMENT", BUYER, SELLER)))).isEmpty();
    }

    @Test
    void invoiceIssuedIsATransactionalInvoiceMailForTheBuyerWithoutAmounts() {
        List<NotificationIntent> out = router.route(event("billing-events", "InvoiceIssued", """
                {"orderId":"%s","invoiceNumber":"FV/2026/11/0001","kind":"GOODS","issuerCompanyId":"%s",
                 "buyerCompanyId":"%s","gross":{"amount":"1230.00","currency":"PLN"}}""".formatted(UUID.randomUUID(), SELLER, BUYER)));
        assertThat(out).singleElement().satisfies(i -> {
            assertThat(i.companyId()).isEqualTo(BUYER);
            assertThat(i.category()).isEqualTo("invoices");
            assertThat(i.type()).isEqualTo("PAYMENT");
            assertThat(i.email()).isTrue();
            assertThat(i.title() + i.message()).doesNotContain("1230");
        });
    }

    @Test
    void deliveryFailedAlertsBuyerSellerAndPlatformDispatch() {
        List<NotificationIntent> out = router.route(event("logistics-events", "ShipmentDeliveryFailed", """
                {"orderId":"%s","shipmentId":"%s","shipmentNumber":"DST/2026/11/0087","stage":"DELIVERY",
                 "reason":"NO_RECIPIENT","attempt":1,"willRetry":true,"buyerCompanyId":"%s","sellerCompanyId":"%s"}
                """.formatted(UUID.randomUUID(), UUID.randomUUID(), BUYER, SELLER)));
        assertThat(out).extracting(NotificationIntent::companyId).containsExactly(BUYER, SELLER, PLATFORM);
        assertThat(out).allMatch(i -> i.type().equals("ALERT") && i.category().equals("risk") && i.email());
        assertThat(out.get(2).roles()).containsExactly("LOGISTICS_OPERATOR");
    }

    @Test
    void cancelledStageAndLowRiskProduceNothing() {
        assertThat(router.route(event("logistics-events", "ShipmentDeliveryFailed", """
                {"orderId":"%s","stage":"CANCELLED","buyerCompanyId":"%s"}""".formatted(UUID.randomUUID(), BUYER))))
                .isEmpty();
        assertThat(router.route(event("logistics-events", "DeliveryRiskChanged", """
                {"shipmentNumber":"DST/1","risk":"MEDIUM","buyerCompanyId":"%s"}""".formatted(BUYER)))).isEmpty();
    }

    @Test
    void planningRunGoesToPlatformPlanners() {
        List<NotificationIntent> out = router.route(event("logistics-events", "PlanningRunCompleted", """
                {"planningRunId":"1188","trips":3,"unassigned":1}"""));
        assertThat(out).singleElement().satisfies(i -> {
            assertThat(i.companyId()).isEqualTo(PLATFORM);
            assertThat(i.roles()).containsExactlyInAnyOrder("LOGISTICS_OPERATOR", "LOGISTICS_PLANNER");
            assertThat(i.message()).contains("nieprzypisane");
        });
    }

    @Test
    void logisticsEventWithoutPartiesDoesNotFallBackToCarrierTenant() {
        List<NotificationIntent> out = router.route(new DomainEvent(UUID.randomUUID(), "logistics-events",
                "ShipmentPickedUp", PLATFORM, json.readTree("{\"shipmentNumber\":\"DST/1\"}")));
        assertThat(out).isEmpty();
    }

    @Test
    void unknownEventIsIgnored() {
        assertThat(router.route(event("order-events", "SomethingElse", "{}"))).isEmpty();
    }
    // F-43: payment notifications name the order (ZAM/…), never the internal UUID

    @Test
    void paymentReceivedShowsOrderNumberAndInvoiceNumberNotUuids() {
        UUID orderId = UUID.randomUUID();
        UUID invoiceId = UUID.randomUUID();
        List<NotificationIntent> out = router.route(new DomainEvent(UUID.randomUUID(), "billing-events",
                "PaymentReceived", BUYER, json.readTree("""
                {"orderId":"%s","orderNumber":"ZAM/2026/11/0142","invoiceId":"%s","invoiceNumber":"FV/2026/11/0007",
                 "issuerCompanyId":"%s","paymentId":"%s","method":"CARD","amount":{"amount":"10.00","currency":"PLN"}}
                """.formatted(orderId, invoiceId, SELLER, UUID.randomUUID()))));
        assertThat(out).extracting(NotificationIntent::companyId).containsExactly(SELLER, BUYER);
        assertThat(out).allSatisfy(i -> {
            assertThat(i.title()).endsWith("ZAM/2026/11/0142");
            assertThat(i.referenceId()).isEqualTo("ZAM/2026/11/0142");
            assertThat(i.message()).contains("FV/2026/11/0007");
            assertThat(i.title() + i.message() + i.referenceId()).doesNotContain(orderId.toString())
                    .doesNotContain(invoiceId.toString());
        });
    }

    @Test
    void paymentReceivedWithoutNumbersNeverShowsAFullUuid() {
        UUID invoiceId = UUID.randomUUID();
        List<NotificationIntent> out = router.route(new DomainEvent(UUID.randomUUID(), "billing-events",
                "PaymentReceived", BUYER, json.readTree("""
                {"invoiceId":"%s","paymentId":"%s"}""".formatted(invoiceId, UUID.randomUUID()))));
        assertThat(out).singleElement().satisfies(i ->
                assertThat(i.title() + i.referenceId()).doesNotContain(invoiceId.toString()));
    }

    @Test
    void orderPaymentCompletedNotifiesBuyerAndSellerWithOrderNumber() {
        UUID orderId = UUID.randomUUID();
        List<NotificationIntent> out = router.route(new DomainEvent(UUID.randomUUID(), "billing-events",
                "OrderPaymentCompleted", BUYER, json.readTree("""
                {"orderId":"%s","orderNumber":"ZAM/2026/11/0142","sellerCompanyId":"%s","buyerCompanyId":"%s",
                 "paidTotal":{"amount":"10.00","currency":"PLN"}}""".formatted(orderId, SELLER, BUYER))));
        assertThat(out).extracting(NotificationIntent::companyId).containsExactly(BUYER, SELLER);
        assertThat(out).allSatisfy(i -> assertThat(i.title()).isEqualTo("Zamówienie ZAM/2026/11/0142 opłacone"));
    }

    @Test
    void paymentFailedAndOverdueUseHumanNumbers() {
        UUID orderId = UUID.randomUUID();
        List<NotificationIntent> failed = router.route(new DomainEvent(UUID.randomUUID(), "billing-events",
                "PaymentFailed", BUYER, json.readTree("""
                {"orderId":"%s","orderNumber":"ZAM/2026/11/0142","invoiceId":"%s","failureCode":"CARD_DECLINED"}
                """.formatted(orderId, UUID.randomUUID()))));
        assertThat(failed).singleElement().satisfies(i ->
                assertThat(i.title()).isEqualTo("Płatność nieudana: ZAM/2026/11/0142"));
        List<NotificationIntent> overdue = router.route(new DomainEvent(UUID.randomUUID(), "billing-events",
                "InvoiceOverdue", BUYER, json.readTree("""
                {"orderId":"%s","orderNumber":"ZAM/2026/11/0142","invoiceId":"%s","invoiceNumber":"FV/2026/11/0007",
                 "daysOverdue":3}""".formatted(orderId, UUID.randomUUID()))));
        assertThat(overdue).singleElement().satisfies(i ->
                assertThat(i.title()).isEqualTo("Faktura FV/2026/11/0007 jest po terminie"));
    }

    @Test
    void earlyRfqCloseTellsBiddingAndInvitedSellersOnceAndTheBuyer() {
        UUID rfqId = UUID.randomUUID();
        UUID other = UUID.fromString("00000000-0000-0000-0000-000000000030");
        List<NotificationIntent> out = router.route(event("rfq-events", "RfqClosed", """
                {"rfqId":"%s","rfqNumber":"ZO/2026/11/0018","buyerCompanyId":"%s","reason":"BUYER",
                 "notifiedSellerIds":["%s"],"invitedSellerIds":["%s","%s"]}""".formatted(rfqId, BUYER, SELLER, SELLER, other)));
        assertThat(out).extracting(NotificationIntent::companyId).containsExactly(SELLER, other, BUYER);
        assertThat(out).allSatisfy(i -> {
            assertThat(i.type()).isEqualTo("RFQ");
            assertThat(i.category()).isEqualTo("rfq");
            assertThat(i.title()).isEqualTo("Zapytanie ZO/2026/11/0018 zamknięte przed terminem");
        });
        assertThat(out.get(0).roles()).containsExactlyInAnyOrder("SALES_MANAGER", "COMPANY_ADMIN");
        assertThat(out.get(0).href()).isEqualTo("/supplier/bids/board/" + rfqId);
        assertThat(out.get(2).href()).isEqualTo("/buyer/requests/" + rfqId + "/compare");
    }

    @Test
    void deadlineCloseWithoutSellerListsNotifiesOnlyTheBuyer() {
        List<NotificationIntent> out = router.route(event("rfq-events", "RfqClosed", """
                {"rfqId":"%s","rfqNumber":"ZO/2026/11/0019","buyerCompanyId":"%s","reason":"DEADLINE"}
                """.formatted(UUID.randomUUID(), BUYER)));
        assertThat(out).singleElement().satisfies(i -> {
            assertThat(i.companyId()).isEqualTo(BUYER);
            assertThat(i.title()).isEqualTo("Zapytanie ZO/2026/11/0019 zamknięte");
        });
    }

    @Test
    void rfqCancelledNotifiesTheRejectedSellers() {
        List<NotificationIntent> out = router.route(event("rfq-events", "RfqCancelled", """
                {"rfqId":"%s","rfqNumber":"ZO/2026/11/0020","buyerCompanyId":"%s","notifiedSellerIds":["%s","bad"]}
                """.formatted(UUID.randomUUID(), BUYER, SELLER)));
        assertThat(out).singleElement().satisfies(i -> {
            assertThat(i.companyId()).isEqualTo(SELLER);
            assertThat(i.title()).isEqualTo("Zapytanie ZO/2026/11/0020 anulowane");
        });
    }
}
