package com.marianciuc.nexifly.notification.routing;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.notification.config.NotificationProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Matrix event → recipients (vault note 12 §2) for the topics this service consumes: {@code order-events},
 * {@code billing-events}, {@code logistics-events}, {@code rfq-events}, {@code user-events},
 * {@code integration-events}, {@code inventory-events}, {@code analytics-events}. Edition-1 texts are Polish;
 * edition-2 routes ({@link EditionTwoRoutes}) use the pl/en/ru {@link NotificationTemplates}. Texts contain no amounts
 * or bank details (note 12 §8) and the link points to the screen of the recipient's side.
 */
@Component
public class NotificationRouter {

    static final String ORDER = "ORDER";
    static final String PAYMENT = "PAYMENT";
    static final String LOGISTICS = "LOGISTICS";
    static final String ALERT = "ALERT";
    static final String RFQ = "RFQ";

    private static final Set<String> BUYER = Set.of("PURCHASER", "COMPANY_ADMIN");
    private static final Set<String> SELLER = Set.of("SALES_MANAGER", "COMPANY_ADMIN");
    private static final Set<String> SELLER_WAREHOUSE = Set.of("SALES_MANAGER", "WAREHOUSE_OPERATOR");
    private static final Set<String> SELLER_DOCKS = Set.of("WAREHOUSE_SUPERVISOR", "WAREHOUSE_OPERATOR");
    private static final Set<String> BUYER_FINANCE = Set.of("PURCHASER", "COMPANY_ADMIN", "COMPANY_FINANCE");
    private static final Set<String> SELLER_FINANCE = Set.of("SALES_MANAGER", "COMPANY_FINANCE");
    private static final Set<String> DISPATCH = Set.of("LOGISTICS_OPERATOR");
    private static final Set<String> PLANNERS = Set.of("LOGISTICS_OPERATOR", "LOGISTICS_PLANNER");

    /** OrderStatusChanged targets that notify the parties (note 12 §2). */
    private static final Map<String, String> ORDER_STATUS_PL = Map.of(
            "RESERVED", "towar zarezerwowany",
            "IN_PROCESSING", "w realizacji",
            "SHIPPED", "w drodze",
            "DELIVERED", "doręczone",
            "COMPLETED", "zakończone");

    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("dd.MM HH:mm", Locale.ROOT)
            .withZone(ZoneId.of("Europe/Warsaw"));

    private final UUID platformCompanyId;
    private final EditionTwoRoutes rev2;

    @Autowired
    public NotificationRouter(NotificationProperties properties, NotificationTemplates templates,
                              ShipmentPartyLookup shipments) {
        this.platformCompanyId = properties.platformCompanyId();
        this.rev2 = new EditionTwoRoutes(platformCompanyId, templates, shipments);
    }

    /** Without the shipment projection (tests, tools). */
    public NotificationRouter(NotificationProperties properties) {
        this(properties, new NotificationTemplates(), ShipmentPartyLookup.NONE);
    }

    public List<NotificationIntent> route(DomainEvent e) {
        if (e.eventType() == null) {
            return List.of();
        }
        if (directShipmentEvent(e)) {
            return List.of(); // direct-sale deliveries of a partner fleet concern no marketplace party (WS-6 §5.10)
        }
        return switch (e.eventType()) {
            // ------------------------------------------------------------------ order-events
            case "OrderSubmitted" -> orderSubmitted(e);
            case "OrderStatusChanged" -> orderStatusChanged(e);
            case "OrderCancelled" -> orderCancelled(e);
            case "OrderDisputed" -> orderDisputed(e);
            case "OrderRiskReviewRequested" -> rev2.orderRiskReviewRequested(e);
            case "OrderRiskReviewDecided" -> rev2.orderRiskReviewDecided(e);
            // ------------------------------------------------------------------ billing-events
            case "InvoiceIssued" -> invoiceIssued(e);
            case "PaymentReceived" -> paymentReceived(e);
            case "PaymentFailed", "InvoiceOverdue" -> paymentProblem(e);
            case "OrderPaymentCompleted" -> orderPaid(e);
            // ------------------------------------------------------------------ logistics-events
            case "ShipmentPlanned" -> shipmentPlanned(e);
            case "ShipmentPickedUp" -> shipmentPickedUp(e);
            case "ShipmentDelivered" -> shipmentDelivered(e);
            case "ShipmentDeliveryFailed" -> shipmentDeliveryFailed(e);
            case "PlanningRunCompleted" -> planningRunCompleted(e);
            case "DockSlotsAssigned", "DockSlotChanged" -> dockSlots(e);
            case "SealMismatchDetected" -> sealMismatch(e);
            case "DeliveryRiskChanged" -> deliveryRisk(e);
            case "TransportDocumentIssued" -> rev2.transportDocumentIssued(e);
            // ------------------------------------------------------------------ rfq-events
            case "RfqClosed" -> rfqClosed(e);
            case "RfqCancelled" -> rfqCancelled(e);
            case "RfqPublished" -> rev2.rfqPublished(e);
            case "BidSubmitted" -> rev2.bidSubmitted(e);
            case "RfqAwarded" -> rev2.rfqAwarded(e);
            case "CounterOfferSent" -> rev2.counterOfferSent(e);
            case "CounterOfferAnswered" -> rev2.counterOfferAnswered(e);
            // ------------------------------------------------------------------ user-events
            case "CompanyVerified" -> rev2.companyVerified(e);
            case "CompanyBlocked" -> rev2.companyBlocked(e);
            case "CompanyVerificationChecked" -> rev2.companyVerificationChecked(e);
            case "CompanyReverificationRequired" -> rev2.companyReverificationRequired(e);
            // ------------------------------------------------------------------ integration-events
            case "ImportJobCompleted" -> rev2.importJobCompleted(e);
            case "ImportJobFailed" -> rev2.importJobFailed(e);
            case "OutboundDeliveryFailed" -> rev2.outboundDeliveryFailed(e);
            // ------------------------------------------------------------------ inventory-events
            case "StockLevelLow" -> rev2.stockLevelLow(e);
            case "GoodsReceiptPosted" -> rev2.goodsReceiptPosted(e);
            case "CostAdjusted" -> rev2.costAdjusted(e);
            case "RebalanceProposed" -> rev2.rebalanceProposed(e);
            case "ProductProposalDecided" -> rev2.productProposalDecided(e);
            case "MasterProductMerged" -> rev2.masterProductMerged(e);
            case "BatchRecalled" -> rev2.batchRecalled(e);
            // ------------------------------------------------------------------ analytics-events
            case "SellerReliabilityScored" -> rev2.sellerReliabilityScored(e);
            default -> List.of();
        };
    }

    // ---------------------------------------------------------------------------------------------- orders

    private List<NotificationIntent> orderSubmitted(DomainEvent e) {
        String number = orderRef(e);
        return list(intent(seller(e), SELLER_WAREHOUSE, ORDER, "orders",
                "Nowe zamówienie " + number,
                "Kupujący złożył zamówienie. Sprawdź pozycje i przygotuj realizację.",
                number, "/supplier/orders", "Sprzedaż", "order-new-seller", true));
    }

    private List<NotificationIntent> orderStatusChanged(DomainEvent e) {
        String to = e.text("to");
        String label = to == null ? null : ORDER_STATUS_PL.get(to);
        if (label == null) {
            return List.of();
        }
        boolean email = "DELIVERED".equals(to) || "COMPLETED".equals(to);
        String number = orderRef(e);
        String buyerMessage = "DELIVERED".equals(to)
                ? "Potwierdź odbiór lub zgłoś spór w ciągu 72 godz."
                : "Status zamówienia: " + label + ".";
        return list(
                intent(buyer(e), Set.of("PURCHASER"), ORDER, "orders",
                        "Zamówienie " + number + " — " + label, buyerMessage,
                        number, "/buyer/orders", "Zakupy", "order-status", email),
                intent(seller(e), Set.of("SALES_MANAGER"), ORDER, "orders",
                        "Zamówienie " + number + " — " + label, "Status zamówienia: " + label + ".",
                        number, "/supplier/orders", "Sprzedaż", "order-status", email));
    }

    private List<NotificationIntent> orderCancelled(DomainEvent e) {
        String number = orderRef(e);
        String reason = reasonPl(e.text("reason"));
        String message = "Zamówienie zostało anulowane" + (reason == null ? "." : " (" + reason + ").");
        return list(
                intent(buyer(e), BUYER, ORDER, "orders", "Zamówienie " + number + " anulowane", message,
                        number, "/buyer/orders", "Zakupy", "order-cancelled", true),
                intent(seller(e), SELLER, ORDER, "orders", "Zamówienie " + number + " anulowane", message,
                        number, "/supplier/orders", "Sprzedaż", "order-cancelled", true));
    }

    private List<NotificationIntent> orderDisputed(DomainEvent e) {
        String number = orderRef(e);
        return list(intent(seller(e), SELLER, ALERT, "risk", "Spór do zamówienia " + number,
                "Kupujący zgłosił reklamację. Odpowiedz w panelu zamówienia.",
                number, "/supplier/orders", "Sprzedaż", "dispute-opened", true));
    }

    // ---------------------------------------------------------------------------------------------- billing

    private List<NotificationIntent> invoiceIssued(DomainEvent e) {
        String number = e.first("invoiceNumber", "invoiceId");
        String kind = e.text("kind");
        if ("COMMISSION".equals(kind)) {
            return list(intent(e.firstUuid("issuedToCompanyId", "buyerCompanyId", "sellerCompanyId"),
                    Set.of("COMPANY_FINANCE", "COMPANY_ADMIN"), PAYMENT, "invoices",
                    "Faktura prowizyjna " + number, "Wystawiono fakturę za prowizję platformy.",
                    number, "/supplier/finance", "Faktury", "invoice-issued", true));
        }
        String what = "TRANSPORT".equals(kind) ? "za transport" : "za towar";
        return list(intent(buyer(e), BUYER_FINANCE, PAYMENT, "invoices",
                "Nowa faktura " + number, "Wystawiono fakturę " + what + ". Sprawdź termin płatności.",
                number, "/buyer/invoices", "Faktury", "invoice-issued", true));
    }

    private List<NotificationIntent> paymentReceived(DomainEvent e) {
        // the order number (ZAM/…) is what both sides know; the invoice number goes into the text (F-43)
        String ref = orderRef(e);
        String invoice = e.first("invoiceNumber");
        List<NotificationIntent> out = new ArrayList<>();
        UUID issuer = e.firstUuid("issuerCompanyId", "sellerCompanyId");
        if (issuer != null) {
            out.add(intent(issuer, SELLER_FINANCE, PAYMENT, "invoices", "Wpłata zaksięgowana: " + ref,
                    invoice == null ? "Kupujący opłacił fakturę." : "Kupujący opłacił fakturę " + invoice + ".",
                    ref, "/supplier/finance", "Finanse", "payment-received", false));
        }
        out.add(intent(buyer(e), BUYER_FINANCE, PAYMENT, "invoices", "Płatność przyjęta: " + ref,
                invoice == null ? "Dziękujemy, płatność została zaksięgowana."
                        : "Dziękujemy, płatność za fakturę " + invoice + " została zaksięgowana.",
                ref, "/buyer/invoices", "Faktury", "payment-received", false));
        return list(out.toArray(NotificationIntent[]::new));
    }

    private List<NotificationIntent> paymentProblem(DomainEvent e) {
        boolean overdue = "InvoiceOverdue".equals(e.eventType());
        String invoice = e.first("invoiceNumber");
        String order = orderRef(e);
        String title = overdue
                ? (invoice == null ? "Faktura do zamówienia " + order : "Faktura " + invoice) + " jest po terminie"
                : "Płatność nieudana: " + order;
        String message = overdue ? "Ureguluj należność, aby uniknąć blokady zakupów."
                : "Spróbuj ponownie lub zapłać przelewem.";
        return list(intent(buyer(e), BUYER_FINANCE, PAYMENT, "invoices", title, message,
                overdue && invoice != null ? invoice : order, "/buyer/invoices", "Faktury", "payment-problem", true));
    }

    private List<NotificationIntent> orderPaid(DomainEvent e) {
        String number = orderRef(e);
        return list(
                intent(buyer(e), Set.of("PURCHASER"), PAYMENT, "invoices", "Zamówienie " + number + " opłacone",
                        "Płatność kompletna. Sprzedawca rozpocznie realizację.", number, "/buyer/orders",
                        "Zakupy", "payment-received", false),
                intent(seller(e), SELLER_WAREHOUSE, PAYMENT, "orders", "Zamówienie " + number + " opłacone",
                        "Możesz rozpocząć kompletację.", number, "/supplier/orders", "Sprzedaż",
                        "payment-received", false));
    }

    // ---------------------------------------------------------------------------------------------- logistics

    private static final Set<String> SHIPMENT_EVENTS = Set.of("ShipmentPlanned", "ShipmentPickedUp", "ShipmentDelivered",
            "ShipmentDeliveryFailed", "ShipmentCancelled", "SealMismatchDetected", "DeliveryRiskChanged");

    private static boolean directShipmentEvent(DomainEvent e) {
        return SHIPMENT_EVENTS.contains(e.eventType()) && "DIRECT".equals(e.text("kind"));
    }

    /**
     * Carrier staff are notified through the platform company, and only when the platform carried the shipment, run or
     * trip: partner staff get no platform notifications in WS-6 (plan decision 10). Events without
     * {@code carrierKind} predate WS-6 and are platform events.
     */
    private boolean platformCarrier(DomainEvent e) {
        String kind = e.text("carrierKind");
        return kind == null || "PLATFORM".equals(kind);
    }

    private NotificationIntent platformStaff(DomainEvent e, Set<String> roles, String type, String category,
                                             String title, String message, String ref, String href, String source,
                                             String template, boolean email) {
        return intent(platformCarrier(e) ? platformCompanyId : null, roles, type, category, title, message, ref, href,
                source, template, email);
    }

    private List<NotificationIntent> shipmentPlanned(DomainEvent e) {
        String ref = shipmentRef(e);
        String eta = time(e.first("deliveryEta"));
        String pickup = time(e.first("pickupEta"));
        return list(
                intent(buyer(e), Set.of("PURCHASER"), LOGISTICS, "orders", "Dostawa zaplanowana: " + ref,
                        eta == null ? "Przesyłka została przypisana do kursu." : "Planowana dostawa: " + eta + ".",
                        ref, "/buyer/orders", "Zakupy", "shipment-planned", true),
                intent(seller(e), SELLER_WAREHOUSE, LOGISTICS, "orders", "Odbiór zaplanowany: " + ref,
                        pickup == null ? "Kierowca odbierze towar zgodnie z planem." : "Planowany odbiór: " + pickup + ".",
                        ref, "/supplier/loading", "Sprzedaż", "shipment-planned", true));
    }

    private List<NotificationIntent> shipmentPickedUp(DomainEvent e) {
        String ref = shipmentRef(e);
        return list(
                intent(buyer(e), Set.of("PURCHASER"), LOGISTICS, "orders", "Przesyłka w drodze: " + ref,
                        "Kierowca odebrał towar od sprzedawcy.", ref, "/buyer/orders", "Zakupy",
                        "shipment-picked-up", false),
                intent(seller(e), SELLER_WAREHOUSE, LOGISTICS, "orders", "Towar odebrany: " + ref,
                        "Przesyłka opuściła magazyn.", ref, "/supplier/orders", "Sprzedaż",
                        "shipment-picked-up", false));
    }

    private List<NotificationIntent> shipmentDelivered(DomainEvent e) {
        String ref = shipmentRef(e);
        boolean inFull = !"false".equalsIgnoreCase(e.text("inFull"));
        String buyerMessage = inFull ? "Potwierdź odbiór lub zgłoś spór w ciągu 72 godz."
                : "Doręczono z brakami. Sprawdź protokół i w razie potrzeby zgłoś spór.";
        return list(
                intent(buyer(e), Set.of("PURCHASER"), LOGISTICS, "orders", "Przesyłka doręczona: " + ref,
                        buyerMessage, ref, "/buyer/orders", "Zakupy", "shipment-delivered", false),
                intent(seller(e), Set.of("SALES_MANAGER"), LOGISTICS, "orders", "Przesyłka doręczona: " + ref,
                        inFull ? "Kupujący otrzymał towar." : "Doręczono z brakami.", ref, "/supplier/orders",
                        "Sprzedaż", "shipment-delivered", false));
    }

    private List<NotificationIntent> shipmentDeliveryFailed(DomainEvent e) {
        String ref = shipmentRef(e);
        String stage = e.text("stage");
        if ("CANCELLED".equals(stage)) {
            return List.of();
        }
        boolean retry = "true".equalsIgnoreCase(e.text("willRetry"));
        String message = (retry ? "Przesyłka wróci do planowania na kolejny kurs."
                : "Kolejna próba nie jest planowana — sprawa trafi do moderatora.")
                + (reasonPl(e.text("reason")) == null ? "" : " Powód: " + reasonPl(e.text("reason")) + ".");
        String title = ("PICKUP".equals(stage) ? "Nieudany odbiór: " : "Nieudana dostawa: ") + ref;
        return list(
                intent(buyer(e), Set.of("PURCHASER"), ALERT, "risk", title, message, ref, "/buyer/orders",
                        "Zakupy", "delivery-failed", true),
                intent(seller(e), SELLER_WAREHOUSE, ALERT, "risk", title, message, ref, "/supplier/orders",
                        "Sprzedaż", "delivery-failed", true),
                platformStaff(e, DISPATCH, ALERT, "risk", title, message, ref, "/logistics/at-risk",
                        "Logistyka", "delivery-failed", true));
    }

    private List<NotificationIntent> planningRunCompleted(DomainEvent e) {
        String run = e.first("planningRunNumber", "planningRunId");
        String trips = e.text("trips");
        String unassigned = e.text("unassigned");
        String message = "Kursy: " + (trips == null ? "—" : trips)
                + (unassigned == null || "0".equals(unassigned) ? "." : ", nieprzypisane przesyłki: " + unassigned + ".");
        return list(platformStaff(e, PLANNERS, LOGISTICS, "orders", "Plan tras gotowy (przebieg " + run + ")",
                message, run, "/logistics/planner", "Logistyka", "planning-ready", false));
    }

    private List<NotificationIntent> dockSlots(DomainEvent e) {
        String date = e.first("date", "deliveryDate");
        boolean changed = "DockSlotChanged".equals(e.eventType());
        String title = changed ? "Zmiana slotu załadunku" : "Nowe sloty załadunku" + (date == null ? "" : " na " + date);
        return list(intent(e.firstUuid("sellerCompanyId", "warehouseOwnerCompanyId", "ownerCompanyId"),
                SELLER_DOCKS, LOGISTICS, "orders", title,
                "Potwierdź sloty przy rampie do 18:00.", e.first("tripNumber", "warehouseCode"),
                "/supplier/loading", "Magazyn", "dock-slot", true));
    }

    private List<NotificationIntent> sealMismatch(DomainEvent e) {
        String ref = shipmentRef(e);
        String message = "Numer plomby przy dostawie nie zgadza się z zapisanym przy odbiorze.";
        return list(
                platformStaff(e, DISPATCH, ALERT, "risk", "Niezgodna plomba: " + ref, message, ref,
                        "/logistics/routes", "Logistyka", "seal-mismatch", true),
                intent(buyer(e), Set.of("PURCHASER"), ALERT, "risk", "Niezgodna plomba: " + ref,
                        message + " Sprawdź towar przy odbiorze.", ref, "/buyer/orders", "Zakupy",
                        "seal-mismatch", true));
    }

    private List<NotificationIntent> deliveryRisk(DomainEvent e) {
        if (!"HIGH".equals(e.first("risk", "level", "to"))) {
            return List.of();
        }
        String ref = shipmentRef(e);
        String eta = time(e.first("eta", "deliveryEta"));
        return list(
                platformStaff(e, DISPATCH, ALERT, "risk", "Ryzyko opóźnienia: " + ref,
                        "Przesyłka może nie zmieścić się w oknie dostawy.", ref, "/logistics/at-risk",
                        "Logistyka", "delivery-risk", false),
                intent(buyer(e), Set.of("PURCHASER"), ALERT, "risk", "Możliwe opóźnienie dostawy: " + ref,
                        eta == null ? "Przewoźnik informuje o możliwym opóźnieniu." : "Nowa przewidywana godzina: " + eta + ".",
                        ref, "/buyer/orders", "Zakupy", "delivery-risk", true));
    }

    // ---------------------------------------------------------------------------------------------- helpers

    private static UUID buyer(DomainEvent e) {
        UUID id = e.firstUuid("buyerCompanyId");
        // billing events are mostly caused by the payer (buyer tenant); logistics ones by the carrier
        return id != null ? id : "logistics-events".equals(e.topic()) ? null : e.tenantId();
    }

    private static UUID seller(DomainEvent e) {
        UUID id = e.firstUuid("sellerCompanyId", "issuerCompanyId");
        return id != null ? id : "order-events".equals(e.topic()) ? e.tenantId() : null;
    }

    /**
     * Human order reference: {@code orderNumber} (ZAM/yyyy/mm/nnnn) from the payload; a raw UUID is never shown in
     * full — events without the number (older producers) fall back to its first 8 characters.
     */
    static String orderRef(DomainEvent e) {
        String number = e.first("orderNumber");
        if (number != null) {
            return number;
        }
        String id = e.first("orderId", "invoiceId");
        return id == null ? "" : id.substring(0, Math.min(8, id.length()));
    }

    private static String shipmentRef(DomainEvent e) {
        String v = e.first("shipmentNumber", "orderNumber");
        return v != null ? v : orderRef(e);
    }

    private static String time(String iso) {
        if (iso == null) {
            return null;
        }
        try {
            return HHMM.format(Instant.parse(iso));
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static String reasonPl(String reason) {
        if (reason == null) {
            return null;
        }
        return switch (reason) {
            case "BUYER" -> "na prośbę kupującego";
            case "PAYMENT_TIMEOUT" -> "brak płatności w terminie";
            case "OUT_OF_STOCK" -> "brak towaru";
            case "MODERATOR" -> "decyzja moderatora";
            case "NO_RECIPIENT" -> "brak odbiorcy";
            case "REFUSED" -> "odmowa przyjęcia";
            case "WRONG_ADDRESS" -> "błędny adres";
            case "NOT_READY" -> "towar niegotowy";
            default -> null;
        };
    }

    // ---------------------------------------------------------------------------------------------- rfq

    /**
     * {@code RfqClosed{reason, notifiedSellerIds[], invitedSellerIds[]}}: the sellers learn that offers are no longer
     * accepted (early close by the buyer, or the deadline); the buyer is told the comparison is open.
     */
    private List<NotificationIntent> rfqClosed(DomainEvent e) {
        String number = e.first("rfqNumber", "rfqId");
        String rfqId = e.text("rfqId");
        boolean early = "BUYER".equals(e.text("reason"));
        String title = "Zapytanie " + number + (early ? " zamknięte przed terminem" : " zamknięte");
        List<NotificationIntent> out = new ArrayList<>();
        for (UUID seller : uuids(e, "notifiedSellerIds", "invitedSellerIds")) {
            out.add(intent(seller, SELLER, RFQ, "rfq", title,
                    early ? "Kupujący zakończył przyjmowanie ofert przed terminem. Nowe oferty nie są przyjmowane."
                            : "Termin składania ofert minął. Nowe oferty nie są przyjmowane.",
                    number, "/supplier/bids/board/" + rfqId, "Przetargi", "rfq-closed", false));
        }
        out.add(intent(e.uuid("buyerCompanyId"), BUYER, RFQ, "rfq", title,
                "Przyjmowanie ofert zakończone. Porównaj oferty i przydziel zamówienie.",
                number, "/buyer/requests/" + rfqId + "/compare", "Zapytania", "rfq-closed", false));
        return list(out.toArray(NotificationIntent[]::new));
    }

    /** {@code RfqCancelled{notifiedSellerIds[], reason}}: the sellers whose bids were rejected. */
    private List<NotificationIntent> rfqCancelled(DomainEvent e) {
        String number = e.first("rfqNumber", "rfqId");
        List<NotificationIntent> out = new ArrayList<>();
        for (UUID seller : uuids(e, "notifiedSellerIds")) {
            out.add(intent(seller, SELLER, RFQ, "rfq", "Zapytanie " + number + " anulowane",
                    "Kupujący anulował zapytanie ofertowe. Twoja oferta została odrzucona.",
                    number, "/supplier/bids", "Przetargi", "rfq-cancelled", false));
        }
        return list(out.toArray(NotificationIntent[]::new));
    }

    /** Distinct company ids of several array fields (order kept). */
    private static List<UUID> uuids(DomainEvent e, String... fields) {
        java.util.LinkedHashSet<UUID> ids = new java.util.LinkedHashSet<>();
        for (String f : fields) {
            var node = e.payload() == null ? null : e.payload().get(f);
            if (node == null || !node.isArray()) {
                continue;
            }
            for (var item : node) {
                try {
                    ids.add(UUID.fromString(item.asString()));
                } catch (IllegalArgumentException ignored) {
                    // not a company id
                }
            }
        }
        return new ArrayList<>(ids);
    }

    private static NotificationIntent intent(UUID companyId, Set<String> roles, String type, String category,
                                             String title, String message, String referenceId, String href,
                                             String source, String template, boolean email) {
        return new NotificationIntent(companyId, roles, type, category, title, message, referenceId, href, source,
                template, email);
    }

    /** Drops intents without a company (event lacks the party). */
    private static List<NotificationIntent> list(NotificationIntent... intents) {
        List<NotificationIntent> out = new ArrayList<>();
        for (NotificationIntent i : intents) {
            if (i.companyId() != null) {
                out.add(i);
            }
        }
        return out;
    }
}
