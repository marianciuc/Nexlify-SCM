package com.marianciuc.nexifly.notification.routing;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import tools.jackson.databind.JsonNode;

/**
 * Routes of the edition-2 rows of the matrix in note 12 §2 (topics {@code rfq-events}, {@code user-events},
 * {@code integration-events}, {@code inventory-events}, {@code analytics-events}, plus the risk-review events of
 * {@code order-events} and {@code TransportDocumentIssued} of {@code logistics-events}). Texts come from
 * {@link NotificationTemplates} (pl/en/ru, rendered per recipient by the dispatcher); the intent carries the Polish
 * rendering as a fallback. Field names follow {@code docs/contracts/events/schemas/*.schema.json}.
 *
 * <p>Events of these topics that the matrix does not list get no notification on purpose (see
 * {@code docs/contracts/events/notification-routing.md}).
 */
final class EditionTwoRoutes {

    static final String STOCK = "STOCK";

    private static final Set<String> SELLER = Set.of("SALES_MANAGER", "COMPANY_ADMIN");
    private static final Set<String> BUYER = Set.of("PURCHASER", "COMPANY_ADMIN");
    private static final Set<String> ADMIN = Set.of("COMPANY_ADMIN");
    private static final Set<String> STOCK_DOCS = Set.of("WAREHOUSE_SUPERVISOR", "COMPANY_FINANCE");
    /** {@code StockLevelLow.notify[]} codes of inventory (stock level settings) → role codes. */
    private static final Map<String, String> LOW_STOCK_NOTIFY = Map.of(
            "WSV", "WAREHOUSE_SUPERVISOR", "SAL", "SALES_MANAGER", "OWN", "COMPANY_ADMIN");
    /** Decisions taken by a moderator; AUTO_LINKED / PROVISIONAL_CREATED answer the seller's own submit at once. */
    private static final Set<String> MODERATOR_DECISIONS = Set.of("APPROVED", "LINKED", "REJECTED");
    private static final Set<String> COUNTER_DECISIONS = Set.of("ACCEPTED", "REVISED", "REJECTED", "EXPIRED");

    private static final ZoneId WARSAW = ZoneId.of("Europe/Warsaw");
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm", Locale.ROOT)
            .withZone(WARSAW);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.ROOT)
            .withZone(WARSAW);

    private final UUID platformCompanyId;
    private final NotificationTemplates templates;
    private final ShipmentPartyLookup shipments;

    EditionTwoRoutes(UUID platformCompanyId, NotificationTemplates templates, ShipmentPartyLookup shipments) {
        this.platformCompanyId = platformCompanyId;
        this.templates = templates;
        this.shipments = shipments == null ? ShipmentPartyLookup.NONE : shipments;
    }

    // ---------------------------------------------------------------------------------------------- rfq-events

    /**
     * {@code RfqPublished}: the invited sellers plus, for {@code CATEGORIES} tenders, the sellers matched by category
     * ({@code matchedSellerIds[]}); a public tender without an invitation list → every seller (all companies with
     * SALES_MANAGER users).
     */
    List<NotificationIntent> rfqPublished(DomainEvent e) {
        String number = e.first("rfqNumber", "rfqId");
        Map<String, String> p = params("number", number, "title", e.text("title"),
                "deadline", dateTime(e.text("deadline")));
        String href = "/supplier/bids/board/" + e.text("rfqId");
        List<NotificationIntent> out = new ArrayList<>();
        List<UUID> invited = uuids(e.payload(), "invitedSellerIds");
        uuids(e.payload(), "matchedSellerIds").stream().filter(id -> !invited.contains(id)).forEach(invited::add);
        invited.remove(e.uuid("buyerCompanyId"));
        for (UUID seller : invited) {
            out.add(intent(seller, SELLER, NotificationRouter.RFQ, "rfq", "rfq-invitation", p, number, href,
                    "@source.tenders", "rfq-invitation", true));
        }
        if (invited.isEmpty() && (bool(e, "public") || "PUBLIC".equals(e.text("visibility")))) {
            out.add(intent(NotificationIntent.ANY_COMPANY, Set.of("SALES_MANAGER"), NotificationRouter.RFQ, "rfq",
                    "rfq-invitation", p, number, href, "@source.tenders", "rfq-invitation", true));
        }
        return out;
    }

    /** {@code BidSubmitted}: the buyer of the tender (company roles; rfq does not send the author user). */
    List<NotificationIntent> bidSubmitted(DomainEvent e) {
        String number = e.first("rfqNumber", "rfqId");
        String revision = e.text("revision");
        boolean revised = revision != null && !"1".equals(revision) && !"0".equals(revision);
        return list(intent(e.uuid("buyerCompanyId"), BUYER, NotificationRouter.RFQ, "rfq",
                revised ? "bid-received.revised" : "bid-received.new",
                params("number", number, "revision", revision, "lines", e.text("linesCovered")),
                number, "/buyer/requests/" + e.text("rfqId"), "@source.requests", "bid-received", false));
    }

    /**
     * {@code RfqAwarded} v2 (one event per award): the winning seller; the sellers who bid but won nothing
     * ({@code notAwardedSellerIds[]}, filled by rfq on the last award of a decision only) get the "not awarded" result.
     */
    List<NotificationIntent> rfqAwarded(DomainEvent e) {
        String number = e.first("rfqNumber", "rfqId");
        List<NotificationIntent> out = new ArrayList<>(list(intent(e.uuid("sellerCompanyId"), SELLER,
                NotificationRouter.RFQ, "rfq", "rfq-result.won", params("number", number), number, "/supplier/bids",
                "@source.tenders", "rfq-result", true)));
        List<UUID> losers = uuids(e.payload(), "notAwardedSellerIds");
        losers.remove(e.uuid("sellerCompanyId"));
        losers.remove(e.uuid("buyerCompanyId"));
        for (UUID seller : losers) {
            out.add(intent(seller, SELLER, NotificationRouter.RFQ, "rfq", "rfq-result.lost", params("number", number),
                    number, "/supplier/bids", "@source.tenders", "rfq-result", true));
        }
        return out;
    }

    List<NotificationIntent> counterOfferSent(DomainEvent e) {
        String number = e.first("rfqNumber", "rfqId");
        String counterId = e.text("counterId");
        return list(intent(e.uuid("sellerCompanyId"), Set.of("SALES_MANAGER"), NotificationRouter.RFQ, "rfq",
                "rfq-counter", params("number", number, "expires", dateTime(e.text("expiresAt"))), number,
                counterId == null ? "/supplier/bids" : "/supplier/bids/counter/" + counterId, "@source.tenders",
                "rfq-counter", true));
    }

    List<NotificationIntent> counterOfferAnswered(DomainEvent e) {
        String decision = e.text("decision");
        if (decision == null || !COUNTER_DECISIONS.contains(decision)) {
            return List.of();
        }
        String number = e.first("rfqNumber", "rfqId");
        return list(intent(e.uuid("buyerCompanyId"), BUYER, NotificationRouter.RFQ, "rfq",
                "rfq-counter-answer." + decision.toLowerCase(Locale.ROOT), params("number", number), number,
                "/buyer/requests/" + e.text("rfqId") + "/compare", "@source.requests", "rfq-counter-answer", false));
    }

    // ---------------------------------------------------------------------------------------------- user-events

    List<NotificationIntent> companyVerified(DomainEvent e) {
        return list(intent(company(e), ADMIN, NotificationRouter.ORDER, "risk", "company-status.verified",
                params("name", e.text("name")), e.text("name"), "/company/verification", "@source.company",
                "company-status", true));
    }

    List<NotificationIntent> companyBlocked(DomainEvent e) {
        String reason = e.text("reason");
        String reasonKey = "reason.blocked." + reason;
        return list(intent(company(e), ADMIN, NotificationRouter.ALERT, "risk", "company-status.blocked",
                params("name", e.text("name"),
                        "reason", "@" + (templates.has(reasonKey) ? reasonKey : "reason.blocked.OTHER")),
                e.text("name"), "/company/verification", "@source.company", "company-status", true));
    }

    /**
     * {@code CompanyVerificationChecked}: every case needs an officer decision after the registry checks (note 37 §5:
     * even LOW is confirmed by an officer), so all VERIFICATION_OFFICER users of the platform are told.
     */
    List<NotificationIntent> companyVerificationChecked(DomainEvent e) {
        boolean partial = "PARTIAL".equals(e.text("checksStatus"));
        String caseId = e.text("caseId");
        return list(intent(platformCompanyId, Set.of("VERIFICATION_OFFICER"), NotificationRouter.ALERT, "risk",
                partial ? "kyb-review.partial" : "kyb-review.complete",
                params("tier", e.text("kybTier"), "points", e.text("points")), caseId,
                caseId == null ? "/admin/verification" : "/admin/verification/" + caseId, "@source.verification",
                "kyb-review", false));
    }

    /**
     * {@code CompanyReverificationRequired}: COMPANY_ADMIN, e-mail now (14 days before {@code dueAt}) and reminders
     * 7 and 1 day before; the reminders are dropped when the company is verified or blocked meanwhile.
     */
    List<NotificationIntent> companyReverificationRequired(DomainEvent e) {
        String reason = e.text("reason");
        String reasonKey = "reason.reverify." + reason;
        Instant due = instant(e.text("dueAt"));
        List<Instant> reminders = new ArrayList<>();
        if (due != null) {
            reminders.add(due.minus(Duration.ofDays(7)));
            reminders.add(due.minus(Duration.ofDays(1)));
        }
        Map<String, String> p = params("reason", "@" + (templates.has(reasonKey) ? reasonKey : "reason.reverify.MANUAL"),
                "due", due == null ? null : DATE.format(due));
        return list(new NotificationIntent(company(e), ADMIN, NotificationRouter.ALERT, "risk",
                templates.title("kyb-reverify", NotificationTemplates.DEFAULT_LOCALE, p),
                templates.message("kyb-reverify", NotificationTemplates.DEFAULT_LOCALE, p), null,
                "/company/verification", "@source.company", "kyb-reverify", true, "kyb-reverify", p, null, reminders));
    }

    // ---------------------------------------------------------------------------------------------- integration-events

    List<NotificationIntent> importJobCompleted(DomainEvent e) {
        int failed = integer(e.text("rowsFailed"));
        String job = e.text("jobId");
        return list(intent(company(e), ADMIN, failed > 0 ? NotificationRouter.ALERT : NotificationRouter.ORDER,
                "orders", failed > 0 ? "integration-status.import-partial" : "integration-status.import-ok",
                params("type", e.text("type"), "ok", e.text("rowsOk"), "failed", e.text("rowsFailed")), job,
                job == null ? "/company/integrations" : "/company/integrations/imports/" + job,
                "@source.integrations", "integration-status", failed > 0));
    }

    List<NotificationIntent> importJobFailed(DomainEvent e) {
        String job = e.text("jobId");
        return list(intent(company(e), ADMIN, NotificationRouter.ALERT, "orders", "integration-status.import-failed",
                params("reason", e.text("reasonCode")), job,
                job == null ? "/company/integrations" : "/company/integrations/imports/" + job,
                "@source.integrations", "integration-status", true));
    }

    List<NotificationIntent> outboundDeliveryFailed(DomainEvent e) {
        String status = e.text("lastStatus");
        String sub = e.text("subscriptionId");
        return list(intent(company(e), ADMIN, NotificationRouter.ALERT, "orders", "integration-status.outbound-failed",
                params("attempts", e.text("attempts"), "status", status == null ? "" : " (HTTP " + status + ")"),
                sub, sub == null ? "/company/integrations/webhooks" : "/company/integrations/webhooks/" + sub + "/log",
                "@source.integrations", "integration-status", true));
    }

    // ---------------------------------------------------------------------------------------------- inventory-events

    /** {@code StockLevelLow}: WAREHOUSE_OPERATOR + the roles of the setting's {@code notify[]}; hourly e-mail digest. */
    List<NotificationIntent> stockLevelLow(DomainEvent e) {
        Set<String> roles = new LinkedHashSet<>();
        roles.add("WAREHOUSE_OPERATOR");
        JsonNode notify = e.payload() == null ? null : e.payload().get("notify");
        if (notify != null && notify.isArray()) {
            notify.forEach(n -> {
                String role = LOW_STOCK_NOTIFY.get(n.asString());
                if (role != null) {
                    roles.add(role);
                }
            });
        }
        String sku = e.first("sku", "offerId");
        Map<String, String> p = params("sku", sku, "available", e.text("available"),
                "reorderPoint", e.text("reorderPoint"));
        return list(new NotificationIntent(e.firstUuid("sellerCompanyId", "ownerCompanyId"), roles, STOCK, "orders",
                templates.title("low-stock", NotificationTemplates.DEFAULT_LOCALE, p),
                templates.message("low-stock", NotificationTemplates.DEFAULT_LOCALE, p), sku,
                "/supplier/inventory/stock", "@source.warehouse", "low-stock", true, "low-stock", p,
                NotificationIntent.HOURLY, null));
    }

    List<NotificationIntent> goodsReceiptPosted(DomainEvent e) {
        String number = e.text("number");
        return list(intent(e.firstUuid("ownerCompanyId") != null ? e.firstUuid("ownerCompanyId") : e.tenantId(),
                STOCK_DOCS, STOCK, "orders", "stock-document.pz", params("number", number), number,
                docHref(e), "@source.warehouse", "stock-document", false));
    }

    /** {@code CostAdjusted} carries no company: the envelope tenant is the seller who posted the PZK. */
    List<NotificationIntent> costAdjusted(DomainEvent e) {
        String number = e.text("number");
        return list(intent(e.firstUuid("ownerCompanyId") != null ? e.firstUuid("ownerCompanyId") : e.tenantId(),
                STOCK_DOCS, STOCK, "orders", "stock-document.pzk",
                params("number", number, "ref", e.text("refDocNo"), "qty", e.text("consumedQty")), number,
                docHref(e), "@source.warehouse", "stock-document", false));
    }

    /** {@code RebalanceProposed}: WAREHOUSE_SUPERVISOR, daily e-mail digest. */
    List<NotificationIntent> rebalanceProposed(DomainEvent e) {
        Map<String, String> p = params("qty", e.text("qty"), "until", dateTime(e.text("validUntil")));
        return list(new NotificationIntent(e.uuid("ownerCompanyId"), Set.of("WAREHOUSE_SUPERVISOR"), STOCK, "orders",
                templates.title("rebalance-proposal", NotificationTemplates.DEFAULT_LOCALE, p),
                templates.message("rebalance-proposal", NotificationTemplates.DEFAULT_LOCALE, p),
                e.text("proposalId"), "/supplier/inventory/rebalance", "@source.warehouse", "rebalance-proposal",
                true, "rebalance-proposal", p, NotificationIntent.DAILY, null));
    }

    List<NotificationIntent> productProposalDecided(DomainEvent e) {
        String decision = e.text("decision");
        if (decision == null || !MODERATOR_DECISIONS.contains(decision)) {
            return List.of();
        }
        String reason = e.first("comment", "reason");
        return list(intent(e.uuid("proposerCompanyId"), Set.of("SALES_MANAGER"), STOCK, "orders",
                "catalog-proposal." + decision.toLowerCase(Locale.ROOT), params("reason", reason),
                e.text("proposalId"), "/supplier/catalog/proposals", "@source.catalog", "catalog-proposal", true));
    }

    /**
     * {@code BatchRecalled} (BL-50, note 12 §2 template {@code batch-recall}): the seller (sales, owner, warehouse
     * supervisor) and the COMPANY_ADMIN of every buyer company on the batch's forward trace
     * ({@code affectedBuyerCompanyIds[]}); in-app + e-mail at once. The event does not map orders to buyers, so the
     * buyer text names the batch and the reason, not the order list.
     */
    List<NotificationIntent> batchRecalled(DomainEvent e) {
        String batch = e.first("batchNumber", "batchId");
        String reason = e.text("reason");
        int orders = strings(e.payload(), "affectedOrders").size();
        UUID seller = e.firstUuid("sellerCompanyId") != null ? e.firstUuid("sellerCompanyId") : e.tenantId();
        List<NotificationIntent> out = new ArrayList<>();
        String batchId = e.text("batchId");
        Set<String> sellerRoles = new LinkedHashSet<>(SELLER);
        sellerRoles.add("WAREHOUSE_SUPERVISOR");
        if (seller != null) {
            out.add(intent(seller, sellerRoles, STOCK, "orders", "batch-recall.seller",
                    params("batch", batch, "reason", reason, "orders", String.valueOf(orders),
                            "buyers", String.valueOf(uuids(e.payload(), "affectedBuyerCompanyIds").size())),
                    batch, batchId == null ? "/supplier/inventory/batches" : "/supplier/inventory/batches/" + batchId,
                    "@source.warehouse", "batch-recall", true));
        }
        for (UUID buyer : uuids(e.payload(), "affectedBuyerCompanyIds")) {
            if (buyer.equals(seller)) {
                continue;
            }
            out.add(intent(buyer, ADMIN, NotificationRouter.ALERT, "orders", "batch-recall.buyer",
                    params("batch", batch, "reason", reason), batch, "/buyer/orders", "@source.orders",
                    "batch-recall", true));
        }
        return out;
    }

    /** {@code MasterProductMerged}: sellers of the moved offers ({@code offerMoves[].sellerCompanyId}). */
    List<NotificationIntent> masterProductMerged(DomainEvent e) {
        List<NotificationIntent> out = new ArrayList<>();
        for (UUID seller : nestedUuids(e.payload(), "offerMoves", "sellerCompanyId")) {
            out.add(intent(seller, Set.of("SALES_MANAGER"), STOCK, "orders", "catalog-merged", Map.of(),
                    e.text("toId"), "/supplier/catalog/proposals", "@source.catalog", "catalog-merged", false));
        }
        return out;
    }

    // ---------------------------------------------------------------------------------------------- order-events (risk)

    List<NotificationIntent> orderRiskReviewRequested(DomainEvent e) {
        String number = NotificationRouter.orderRef(e);
        String reviewId = e.text("reviewId");
        List<String> rules = strings(e.payload(), "rules");
        if (rules.isEmpty()) {
            rules = strings(e.payload(), "reasons");
        }
        return list(intent(platformCompanyId, Set.of("FINANCE_OFFICER"), NotificationRouter.ALERT, "risk",
                "risk-review", params("number", number, "rules", rules.isEmpty() ? "—" : String.join(", ", rules),
                        "tier", e.text("tier") == null ? "—" : e.text("tier")),
                number, reviewId == null ? "/admin/risk/reviews" : "/admin/risk/reviews/" + reviewId,
                "@source.risk", "risk-review", true));
    }

    List<NotificationIntent> orderRiskReviewDecided(DomainEvent e) {
        String decision = e.text("decision");
        if (!"APPROVE".equals(decision) && !"REJECT".equals(decision)) {
            return List.of();
        }
        String number = NotificationRouter.orderRef(e);
        boolean approved = "APPROVE".equals(decision);
        return list(intent(e.uuid("buyerCompanyId"), BUYER, approved ? NotificationRouter.ORDER : NotificationRouter.ALERT,
                "risk", approved ? "risk-decision.approve" : "risk-decision.reject", params("number", number), number,
                "/buyer/orders", "@source.orders", "risk-decision", true));
    }

    // ---------------------------------------------------------------------------------------------- analytics-events

    /**
     * {@code SellerReliabilityScored} is published on a badge change only; LOW (&lt; 60) and EXCLUDED (&lt; 40) notify
     * the seller's COMPANY_ADMIN. Older payloads ({@code lowReliability}/{@code excludedFromRanking}) are understood.
     */
    List<NotificationIntent> sellerReliabilityScored(DomainEvent e) {
        String badge = e.text("badge");
        if (badge == null) {
            badge = bool(e, "excludedFromRanking") ? "EXCLUDED" : bool(e, "lowReliability") ? "LOW" : null;
        }
        if (!"LOW".equals(badge) && !"EXCLUDED".equals(badge)) {
            return List.of();
        }
        String score = e.text("score");
        if (score != null) {
            try {
                score = String.valueOf(Math.round(Double.parseDouble(score)));
            } catch (NumberFormatException ignored) {
                // keep the raw value
            }
        }
        return list(intent(company(e), ADMIN, NotificationRouter.ALERT, "risk",
                "EXCLUDED".equals(badge) ? "seller-reliability.excluded" : "seller-reliability.low",
                params("score", score == null ? "—" : score), null, "/supplier/dashboard", "@source.risk",
                "seller-reliability", true));
    }

    // ---------------------------------------------------------------------------------------------- logistics-events

    /**
     * {@code TransportDocumentIssued{documentId, number, kind, tripId, tripNumber, stop, shipmentId}} → the parties of
     * the shipment ("strony wysyłki"): WZ / packing list → seller (sender), POD → seller and buyer, trip documents
     * (CMR, load plan; no shipment) → the sellers of the trip (CMR also its buyers). Parties come from the payload
     * ({@code sellerCompanyIds[]}, {@code buyerCompanyIds[]}, {@code shipmentNumber} — self-contained since logistics
     * names them), else from the local {@code ShipmentPlanned} projection (older events); WS only.
     * The envelope {@code tenantId} (the carrier since WS-6) is never a recipient here; a carrier that is also the
     * seller appears once, as the seller (the company map is keyed by company).
     */
    List<NotificationIntent> transportDocumentIssued(DomainEvent e) {
        String kind = e.text("kind");
        if (kind == null || !templates.has("doc." + kind)) {
            return List.of();
        }
        UUID shipmentId = e.uuid("shipmentId");
        JsonNode sellerIds = e.payload() == null ? null : e.payload().get("sellerCompanyIds");
        List<ShipmentPartyLookup.Parties> parties;
        if (sellerIds != null && sellerIds.isArray()) {
            parties = payloadParties(e, shipmentId);
        } else {
            parties = shipmentId != null
                    ? shipments.byShipment(shipmentId).map(List::of).orElse(List.of())
                    : shipments.byTrip(e.uuid("tripId"));
        }
        boolean toBuyer = "POD".equals(kind) || "CMR".equals(kind);
        String number = e.text("number");
        Map<UUID, Set<String>> companies = new LinkedHashMap<>();
        Map<UUID, String> hrefs = new LinkedHashMap<>();
        for (ShipmentPartyLookup.Parties s : parties) {
            if (s.sellerCompanyId() != null) {
                companies.putIfAbsent(s.sellerCompanyId(), Set.of("SALES_MANAGER", "WAREHOUSE_OPERATOR"));
                hrefs.putIfAbsent(s.sellerCompanyId(), "/supplier/orders");
            }
            if (toBuyer && s.buyerCompanyId() != null) {
                companies.putIfAbsent(s.buyerCompanyId(), Set.of("PURCHASER"));
                hrefs.putIfAbsent(s.buyerCompanyId(), "/buyer/orders");
            }
        }
        String shipment = shipmentId == null || parties.isEmpty() || parties.getFirst().shipmentNumber() == null
                ? "" : " · " + parties.getFirst().shipmentNumber();
        Map<String, String> p = params("kind", "@doc." + kind, "number", number, "trip", e.text("tripNumber"),
                "shipment", shipment);
        List<NotificationIntent> out = new ArrayList<>();
        companies.forEach((company, roles) -> out.add(intent(company, roles, NotificationRouter.LOGISTICS, "orders",
                "transport-document", p, number, hrefs.get(company), "@source.logistics", "transport-document",
                false)));
        return out;
    }

    /** Parties named by the event itself: every seller first, then every buyer (one pseudo-row each). */
    private static List<ShipmentPartyLookup.Parties> payloadParties(DomainEvent e, UUID shipmentId) {
        String shipmentNumber = e.text("shipmentNumber");
        List<ShipmentPartyLookup.Parties> out = new ArrayList<>();
        for (UUID seller : uuids(e.payload(), "sellerCompanyIds")) {
            out.add(new ShipmentPartyLookup.Parties(shipmentId, shipmentNumber, null, seller));
        }
        for (UUID buyer : uuids(e.payload(), "buyerCompanyIds")) {
            out.add(new ShipmentPartyLookup.Parties(shipmentId, shipmentNumber, buyer, null));
        }
        return out;
    }

    // ---------------------------------------------------------------------------------------------- helpers

    private NotificationIntent intent(UUID companyId, Set<String> roles, String type, String category, String textKey,
                                      Map<String, String> params, String referenceId, String href, String source,
                                      String template, boolean email) {
        String pl = NotificationTemplates.DEFAULT_LOCALE;
        return new NotificationIntent(companyId, roles, type, category, templates.title(textKey, pl, params),
                templates.message(textKey, pl, params), referenceId, href, source, template, email, textKey, params,
                null, null);
    }

    private static List<NotificationIntent> list(NotificationIntent intent) {
        return intent.companyId() == null ? List.of() : List.of(intent);
    }

    private static UUID company(DomainEvent e) {
        UUID id = e.uuid("companyId");
        return id != null ? id : e.tenantId();
    }

    private static String docHref(DomainEvent e) {
        String id = e.text("documentId");
        return id == null ? "/supplier/inventory/documents" : "/supplier/inventory/documents/" + id;
    }

    /** Ordered placeholder map; null values become empty strings. */
    static Map<String, String> params(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1] == null ? "" : kv[i + 1]);
        }
        return m;
    }

    private static boolean bool(DomainEvent e, String field) {
        return "true".equalsIgnoreCase(e.text(field));
    }

    private static int integer(String s) {
        try {
            return s == null ? 0 : Integer.parseInt(s.trim());
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    private static Instant instant(String iso) {
        if (iso == null) {
            return null;
        }
        try {
            return Instant.parse(iso);
        } catch (RuntimeException ex) {
            try {
                return LocalDate.parse(iso).atStartOfDay(WARSAW).toInstant();
            } catch (RuntimeException ignored) {
                return null;
            }
        }
    }

    private static String dateTime(String iso) {
        Instant at = instant(iso);
        return at == null ? iso : DATE_TIME.format(at);
    }

    private static List<UUID> uuids(JsonNode payload, String field) {
        List<UUID> out = new ArrayList<>();
        for (String s : strings(payload, field)) {
            UUID id = parse(s);
            if (id != null && !out.contains(id)) {
                out.add(id);
            }
        }
        return out;
    }

    private static List<UUID> nestedUuids(JsonNode payload, String array, String field) {
        List<UUID> out = new ArrayList<>();
        JsonNode node = payload == null ? null : payload.get(array);
        if (node != null && node.isArray()) {
            for (JsonNode item : node) {
                JsonNode v = item.get(field);
                UUID id = v == null || v.isNull() ? null : parse(v.asString());
                if (id != null && !out.contains(id)) {
                    out.add(id);
                }
            }
        }
        return out;
    }

    private static List<String> strings(JsonNode payload, String field) {
        List<String> out = new ArrayList<>();
        JsonNode node = payload == null ? null : payload.get(field);
        if (node != null && node.isArray()) {
            node.forEach(n -> {
                if (!n.isNull()) {
                    out.add(n.asString());
                }
            });
        }
        return out;
    }

    private static UUID parse(String s) {
        try {
            return s == null ? null : UUID.fromString(s);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
