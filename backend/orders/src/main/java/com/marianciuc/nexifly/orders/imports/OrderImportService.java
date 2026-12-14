package com.marianciuc.nexifly.orders.imports;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.orders.checkout.CheckoutService;
import com.marianciuc.nexifly.orders.directory.CompanyDirectory;
import com.marianciuc.nexifly.orders.domain.OrderErrors;
import com.marianciuc.nexifly.orders.domain.OrderStatus;
import com.marianciuc.nexifly.orders.domain.entity.CheckoutGroupEn;
import com.marianciuc.nexifly.orders.domain.entity.CompanyDirectoryEn;
import com.marianciuc.nexifly.orders.domain.entity.DeliveryQuoteEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderEn;
import com.marianciuc.nexifly.orders.pricing.PricedLine;
import com.marianciuc.nexifly.orders.pricing.PricingService;
import com.marianciuc.nexifly.orders.sourcing.CheckoutSourcing;
import com.marianciuc.nexifly.orders.repository.CheckoutGroupRepository;
import com.marianciuc.nexifly.orders.repository.CompanyDirectoryRepository;
import com.marianciuc.nexifly.orders.repository.CompanyRiskRepository;
import com.marianciuc.nexifly.orders.repository.OrderRepository;
import com.marianciuc.nexifly.orders.risk.RiskPolicy;
import com.marianciuc.nexifly.orders.web.Views;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * ERP order import ({@code POST /api/v1/orders/imports}, note 08 §7 T1/T2, flow 44 §2). The acting company
 * (integration's {@code X-Acting-Company-Id}) is the buyer. Prices are ALWAYS server-side (catalog or
 * {@code price_agreements}); the ERP's {@code expectedUnitNet} is only compared: a deviation &gt; 0.5 % creates the
 * order as DRAFT with flag {@code PRICE_MISMATCH}, as does {@code requiresReview} (flag {@code REVIEW}); otherwise the
 * order is SUBMITTED and the normal saga starts. The order is built by
 * {@link CheckoutService#createSellerOrder(CheckoutService.NewOrder)} — the same path as checkout.
 * Idempotent by {@code (buyer, externalRef)}: a repeat returns the existing order with 200 and {@code outcome=EXISTING}.
 *
 * <p>Accepted bodies: the spec form {@code {buyerCompanyId?, sellerCompanyId?, externalRef, lines[{offerId, quantity,
 * expectedUnitNet?}], deliveryLocationId?, requiresReview?}} and integration's generic row form
 * {@code {externalId, source, fields{…}}} where {@code fields} are the CSV columns of one row (one line per row, or a
 * JSON array in {@code fields.lines}); Polish column aliases are recognised (see {@link #LINE_OFFER} etc.).
 */
@Service
public class OrderImportService {

    private static final Logger log = LoggerFactory.getLogger(OrderImportService.class);

    /** Price deviation that sends an import to buyer review (note 08 §7). */
    static final BigDecimal PRICE_TOLERANCE_PCT = new BigDecimal("0.5");
    static final String FLAG_PRICE_MISMATCH = "PRICE_MISMATCH";
    static final String FLAG_REVIEW = "REVIEW";

    private static final Set<String> NOT_VERIFIED = Set.of("NOT_VERIFIED", "PENDING", "REJECTED", "BLOCKED");
    static final List<String> EXTERNAL_REF = List.of("externalRef", "externalId", "nr", "numer", "number",
            "nr_zamowienia", "nr zamówienia");
    static final List<String> SELLER = List.of("sellerCompanyId", "seller", "sprzedawca", "sellerNip", "nip_sprzedawcy",
            "dostawca");
    static final List<String> LOCATION = List.of("deliveryLocationId", "locationId", "lokalizacja", "miejsce_dostawy");
    static final List<String> REVIEW = List.of("requiresReview", "weryfikacja", "do_weryfikacji");
    static final List<String> LINE_OFFER = List.of("offerId", "offer", "oferta", "indeks", "sku");
    static final List<String> LINE_QTY = List.of("quantity", "qty", "ilosc", "ilość");
    static final List<String> LINE_PRICE = List.of("expectedUnitNet", "unitPriceNet", "cena_netto", "cena", "netPrice");

    private final CheckoutService checkout;
    private final PricingService pricing;
    private final CheckoutSourcing sourcing;
    private final CompanyDirectory directory;
    private final CompanyDirectoryRepository directoryRepo;
    private final CompanyRiskRepository risks;
    private final CheckoutGroupRepository groups;
    private final OrderRepository orders;
    private final JsonMapper json;
    private final Clock clock;

    public OrderImportService(CheckoutService checkout, PricingService pricing, CheckoutSourcing sourcing,
                              CompanyDirectory directory, CompanyDirectoryRepository directoryRepo,
                              CompanyRiskRepository risks, CheckoutGroupRepository groups, OrderRepository orders,
                              JsonMapper json, Clock clock) {
        this.checkout = checkout;
        this.pricing = pricing;
        this.sourcing = sourcing;
        this.directory = directory;
        this.directoryRepo = directoryRepo;
        this.risks = risks;
        this.groups = groups;
        this.orders = orders;
        this.json = json;
        this.clock = clock;
    }

    /** Response body (integration reads {@code id}/{@code orderId} and {@code outcome}). */
    public record ImportResult(String id, String orderId, String orderNumber, String status, String outcome,
                               String externalRef, List<String> flags, String totalGross) {
    }

    public record Outcome(ImportResult body, boolean created) {
    }

    /** One requested line before pricing. */
    record RequestedLine(String offerId, int quantity, BigDecimal expectedUnitNet) {
    }

    @Transactional
    public Outcome importOrder(CurrentUser caller, UUID buyer, JsonNode body) {
        if (body == null || !body.isObject()) {
            throw invalid("Request body must be a JSON object");
        }
        JsonNode fields = body.path("fields").isObject() ? body.path("fields") : null;
        String externalRef = text(body, fields, EXTERNAL_REF);
        if (externalRef == null) throw invalid("externalRef is required");
        if (externalRef.length() > 128) throw invalid("externalRef longer than 128 characters");

        String declaredBuyer = text(body, null, List.of("buyerCompanyId"));
        if (declaredBuyer != null && !declaredBuyer.equalsIgnoreCase(buyer.toString())) {
            throw OrderErrors.forbidden(OrderErrors.ORDER_IMPORT_BUYER_MISMATCH,
                    "buyerCompanyId must be the acting company");
        }

        Optional<OrderEn> existing = orders.findByBuyerCompanyIdAndExternalRef(buyer, externalRef);
        if (existing.isPresent()) {
            return new Outcome(result(existing.get(), "EXISTING"), false);
        }

        Optional<CompanyDirectoryEn> buyerInfo = directory.find(buyer);
        if (buyerInfo.isPresent() && NOT_VERIFIED.contains(buyerInfo.get().getStatus())) {
            throw OrderErrors.forbidden(OrderErrors.COMPANY_NOT_VERIFIED, "Buyer company is not verified");
        }

        List<RequestedLine> requested = lines(body, fields);
        // server-side prices (I2): the ERP price is never used, only compared below
        List<PricedLine> priced = pricing.price(buyer, requested.stream()
                .map(l -> new PricingService.LineInput(l.offerId(), l.quantity())).toList());
        Set<UUID> sellers = new LinkedHashSet<>();
        priced.forEach(p -> sellers.add(p.offer().sellerId()));
        if (sellers.size() > 1) {
            throw OrderErrors.unprocessable(OrderErrors.ORDER_IMPORT_MULTIPLE_SELLERS,
                    "An imported order must contain offers of one seller (found " + sellers.size() + ")");
        }
        UUID seller = sellers.iterator().next();
        String declaredSeller = text(body, fields, SELLER);
        if (declaredSeller != null && !sellerMatches(declaredSeller, seller)) {
            throw OrderErrors.unprocessable(OrderErrors.ORDER_IMPORT_SELLER_MISMATCH,
                    "Offers belong to another seller than " + declaredSeller);
        }

        Set<String> flags = new LinkedHashSet<>();
        if (truthy(text(body, fields, REVIEW))) flags.add(FLAG_REVIEW);
        if (priceMismatch(requested, priced)) flags.add(FLAG_PRICE_MISMATCH);

        String locationId = text(body, fields, LOCATION);
        if (locationId == null) locationId = directory.defaultLocationId(buyer).orElse(null);
        if (locationId == null) {
            throw OrderErrors.unprocessable(OrderErrors.GEO_MISSING, "Delivery location is required");
        }
        Views.DeliveryLocation location = directory.location(buyer, locationId);
        if (!location.hasGeo()) {
            throw OrderErrors.unprocessable(OrderErrors.GEO_MISSING, "Delivery location has no coordinates");
        }
        // same sourcing as checkout (BL-57, vault 39 §2.1); the chosen allocation goes to ReserveStock
        DeliveryQuoteEn quote = sourcing.quoteSeller(buyer, seller, locationId, location, priced, null);

        RiskPolicy.BuyerRisk buyerRisk = risks.findById(buyer)
                .map(r -> new RiskPolicy.BuyerRisk(r.getTier(), r.getScore() == null ? null : r.getScore().intValue(),
                        r.getAgeDays(), r.getComputedAt()))
                .orElse(null);
        long unpaid = orders.countByBuyerCompanyIdAndStatusIn(buyer,
                EnumSet.of(OrderStatus.AWAITING_PAYMENT, OrderStatus.PAYMENT_FAILED));

        Instant now = clock.instant();
        CheckoutGroupEn group = new CheckoutGroupEn();
        group.setId(UUID.randomUUID());
        group.setBuyerCompanyId(buyer);
        group.setCreatedByUserId(caller.userId());
        group.setIdempotencyKey("import:" + externalRef);
        group.setRequestHash("import");
        group.setCreatedAt(now);
        groups.save(group);

        String placedBy = "Import ERP " + externalRef;
        OrderEn order = checkout.createSellerOrder(new CheckoutService.NewOrder(buyer, seller, null, "SYSTEM",
                placedBy.length() > 128 ? placedBy.substring(0, 128) : placedBy, "IMPORT", group.getId(), priced,
                quote, location, null, buyerInfo.orElse(null), buyerRisk, unpaid, externalRef, flags));
        log.info("order {} imported for buyer {} from ERP ref {} -> {} {}", order.getOrderNumber(), buyer, externalRef,
                order.getStatus(), flags);
        return new Outcome(result(order, "CREATED"), true);
    }

    // ------------------------------------------------------------------------------------- parsing

    List<RequestedLine> lines(JsonNode body, JsonNode fields) {
        JsonNode array = body.path("lines");
        if (!array.isArray() && fields != null) {
            String raw = text(fields, null, List.of("lines"));
            if (raw != null) {
                try {
                    array = json.readTree(raw);
                } catch (RuntimeException e) {
                    throw invalid("fields.lines is not a JSON array");
                }
            }
        }
        List<RequestedLine> out = new ArrayList<>();
        if (array.isArray()) {
            for (JsonNode l : array) out.add(line(l, null));
        } else if (fields != null && text(fields, null, LINE_OFFER) != null) {
            out.add(line(fields, null));
        }
        if (out.isEmpty()) throw OrderErrors.unprocessable(OrderErrors.CHECKOUT_EMPTY, "Imported order has no lines");
        return out;
    }

    private static RequestedLine line(JsonNode l, JsonNode fallback) {
        String offerId = text(l, fallback, LINE_OFFER);
        String qty = text(l, fallback, LINE_QTY);
        if (offerId == null) throw invalid("line without offerId");
        int quantity;
        try {
            quantity = qty == null ? 0 : new BigDecimal(qty.replace(',', '.').trim()).intValueExact();
        } catch (ArithmeticException | NumberFormatException e) {
            throw invalid("quantity of " + offerId + " is not an integer: " + qty);
        }
        if (quantity <= 0) throw OrderErrors.unprocessable(OrderErrors.OFFER_QTY_RULE, "Quantity must be positive");
        return new RequestedLine(offerId, quantity, decimal(text(l, fallback, LINE_PRICE)));
    }

    /** True when any ERP unit price deviates from the server price by more than {@link #PRICE_TOLERANCE_PCT}. */
    static boolean priceMismatch(List<RequestedLine> requested, List<PricedLine> priced) {
        Map<String, BigDecimal> server = new LinkedHashMap<>();
        priced.forEach(p -> server.put(p.offer().id(), p.unitPriceNet()));
        for (RequestedLine r : requested) {
            BigDecimal s = server.get(r.offerId());
            if (r.expectedUnitNet() == null || s == null) continue;
            if (s.signum() == 0) {
                if (r.expectedUnitNet().signum() != 0) return true;
                continue;
            }
            BigDecimal pct = r.expectedUnitNet().subtract(s).abs().multiply(new BigDecimal("100"))
                    .divide(s, 4, RoundingMode.HALF_UP);
            if (pct.compareTo(PRICE_TOLERANCE_PCT) > 0) return true;
        }
        return false;
    }

    private boolean sellerMatches(String declared, UUID seller) {
        String v = declared.trim();
        try {
            return UUID.fromString(v).equals(seller);
        } catch (IllegalArgumentException notUuid) {
            String nip = v.replaceAll("[^0-9]", "");
            Optional<CompanyDirectoryEn> c = directoryRepo.findFirstByNip(nip);
            return c.isPresent() && c.get().getCompanyId().equals(seller);
        }
    }

    /** First non-blank value of {@code names} in {@code node}, then in {@code fallback}; keys case-insensitive. */
    static String text(JsonNode node, JsonNode fallback, List<String> names) {
        String v = lookup(node, names);
        return v != null || fallback == null ? v : lookup(fallback, names);
    }

    private static String lookup(JsonNode node, List<String> names) {
        if (node == null || !node.isObject()) return null;
        for (String name : names) {
            for (Map.Entry<String, JsonNode> e : node.properties()) {
                if (e.getKey().trim().equalsIgnoreCase(name)) {
                    JsonNode v = e.getValue();
                    if (v == null || v.isNull() || !v.isValueNode()) continue;
                    String s = v.asString().trim();
                    if (!s.isEmpty()) return s;
                }
            }
        }
        return null;
    }

    private static BigDecimal decimal(String raw) {
        if (raw == null) return null;
        // "1 234,50" / "1.234,50" / "17.20" -> 1234.50 / 1234.50 / 17.20
        String v = raw.replaceAll("[\\s\u00a0]", "");
        if (v.contains(",") && v.contains(".")) v = v.replace(".", "");
        v = v.replace(',', '.');
        try {
            return new BigDecimal(v);
        } catch (NumberFormatException e) {
            throw invalid("price is not a number: " + raw);
        }
    }

    private static boolean truthy(String v) {
        if (v == null) return false;
        return switch (v.trim().toLowerCase(Locale.ROOT)) {
            case "true", "1", "yes", "tak", "t", "y" -> true;
            default -> false;
        };
    }

    private static RuntimeException invalid(String detail) {
        return OrderErrors.unprocessable(OrderErrors.ORDER_IMPORT_INVALID, detail);
    }

    private static ImportResult result(OrderEn o, String outcome) {
        List<String> flags = o.getImportFlags() == null || o.getImportFlags().isBlank() ? List.of()
                : List.of(o.getImportFlags().split(","));
        return new ImportResult(o.getId().toString(), o.getId().toString(), o.getOrderNumber(), o.getStatus().name(),
                outcome, o.getExternalRef(), flags, o.getTotalGross().setScale(2, RoundingMode.HALF_UP).toPlainString());
    }
}
