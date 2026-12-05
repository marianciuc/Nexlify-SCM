package com.marianciuc.nexifly.inventory.imports;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import com.marianciuc.nexifly.inventory.catalog.MasterProduct;
import com.marianciuc.nexifly.inventory.catalog.MasterProductRepository;
import com.marianciuc.nexifly.inventory.catalog.MasterProductStatus;
import com.marianciuc.nexifly.inventory.catalog.Offer;
import com.marianciuc.nexifly.inventory.catalog.OfferPriceHistory;
import com.marianciuc.nexifly.inventory.catalog.OfferPriceHistoryRepository;
import com.marianciuc.nexifly.inventory.catalog.OfferRepository;
import com.marianciuc.nexifly.inventory.catalog.OfferStatus;
import com.marianciuc.nexifly.inventory.catalog.OfferViews;
import com.marianciuc.nexifly.inventory.catalog.dto.SellerDtos;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Dec;
import com.marianciuc.nexifly.inventory.common.JsonText;
import com.marianciuc.nexifly.inventory.config.InventoryProperties;
import com.marianciuc.nexifly.inventory.moderation.ProposalSubmitService;
import com.marianciuc.nexifly.inventory.plan.EntitlementsProjection;
import com.marianciuc.nexifly.inventory.stock.InitialStockPort;
import com.marianciuc.nexifly.inventory.stock.Warehouse;
import com.marianciuc.nexifly.inventory.stock.WarehouseRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * ERP imports applied by the integration service (WP-19/WP-32) for the acting seller company:
 * offer upsert by external SKU and goods receipts (PZ drafts). Server-side pricing rules apply as in the UI.
 */
@Service
public class ImportService {

    static final List<MasterProductStatus> LIVE = List.of(MasterProductStatus.ACTIVE, MasterProductStatus.PROVISIONAL);
    static final BigDecimal MIN_MARGIN = BigDecimal.valueOf(5);

    public record OfferImport(String externalSku, String name, String gtin, String netPrice, Integer moq,
                              String warehouseCode, String category, String source) {
    }

    public record ReceiptImport(String type, String externalRef, String source, Map<String, String> fields) {
    }

    /** Price-only import (ERP PRICE list / EDIFACT PRICAT): net unit price, optional currency (PLN) and MOQ. */
    public record PriceImport(String price, String currency, Integer moq) {
    }

    /** Offer matched by GTIN (EDIFACT LIN / PIA): {@code price} = net list price in PLN. */
    public record OfferRef(String id, String sellerId, String sku, String price, String currency, String status,
                           String masterProductId, String gtin) {
    }

    /** outcome: UPDATED | LINKED | PROPOSED | CREATED. */
    public record ImportResult(String outcome, String id, String offerId, String proposalId, String documentId,
                               boolean created) {
    }

    private final OfferRepository offers;
    private final MasterProductRepository products;
    private final OfferPriceHistoryRepository history;
    private final WarehouseRepository warehouses;
    private final ProposalSubmitService proposals;
    private final OfferViews views;
    private final ObjectProvider<InitialStockPort> receipts;
    private final OutboxWriter outbox;
    private final InventoryProperties props;
    private final Clock clock;
    private final EntitlementsProjection entitlements;

    public ImportService(OfferRepository offers, MasterProductRepository products, OfferPriceHistoryRepository history,
                         WarehouseRepository warehouses, ProposalSubmitService proposals, OfferViews views,
                         ObjectProvider<InitialStockPort> receipts, OutboxWriter outbox, InventoryProperties props,
                         Clock clock, EntitlementsProjection entitlements) {
        this.offers = offers;
        this.products = products;
        this.history = history;
        this.warehouses = warehouses;
        this.proposals = proposals;
        this.views = views;
        this.receipts = receipts;
        this.outbox = outbox;
        this.props = props;
        this.clock = clock;
        this.entitlements = entitlements;
    }

    @Transactional
    public ImportResult upsertOffer(String externalId, OfferImport in) {
        UUID seller = Caller.companyId();
        entitlements.requireMarket(seller);
        String sku = in.externalSku() != null && !in.externalSku().isBlank() ? in.externalSku().trim() : externalId;
        BigDecimal net = Dec.parse(in.netPrice(), "netPrice").setScale(2, RoundingMode.HALF_UP);
        if (net.signum() <= 0) {
            throw invalid("netPrice", "IMPORT_PRICE_INVALID", "netPrice must be > 0");
        }
        UUID warehouseId = resolveWarehouse(seller, in.warehouseCode()).map(Warehouse::getId).orElse(null);
        Optional<Offer> existing = offers.findBySellerCompanyId(seller).stream()
                .filter(o -> o.getSku().equalsIgnoreCase(sku)).findFirst();
        if (existing.isPresent()) {
            return updateOffer(existing.get(), net, in.moq());
        }
        Optional<MasterProduct> master = in.gtin() == null || in.gtin().isBlank() ? Optional.empty()
                : products.findFirstByGtinAndStatusIn(in.gtin().replaceAll("\\s+", ""), LIVE);
        int moq = in.moq() == null || in.moq() < 1 ? 1 : in.moq();
        var offerDraft = new SellerDtos.DraftOffer(sku, "FEFO", moq, 1, warehouseId == null ? null : warehouseId.toString());
        var price = new SellerDtos.DraftPrice("manual", Dec.money(net), "0", null,
                List.of(new SellerDtos.PriceTierValue(1, Dec.money(net))));
        var stock = new SellerDtos.DraftStock(true, null, null, null, null, null);
        SellerDtos.SubmitNewProductResult r;
        String outcome;
        if (master.isPresent()) {
            MasterProduct mp = master.get();
            var ref = new SellerDtos.CatalogProduct(mp.getId().toString(), mp.getName(), mp.getBrand(), mp.getGtin(),
                    null, mp.getUnit(), mp.getPallet(), null, null, mp.getStatus().name(), mp.isVerified(), Map.of());
            r = proposals.submitOffer(new SellerDtos.NewProductDraft("offer", ref, null, offerDraft, price, stock, 1.0));
            outcome = "LINKED";
        } else {
            var product = new SellerDtos.DraftProduct(in.name() == null ? sku : in.name(), "", in.gtin(), in.category(),
                    "szt.", new SellerDtos.DraftAttributes("", "", "", "missing"), "0", "", 0, List.of());
            r = proposals.submitProposal(new SellerDtos.NewProductDraft("proposal", null, product, offerDraft, price,
                    stock, 0.0));
            outcome = "PROPOSED";
        }
        return new ImportResult(outcome, r.offerId(), r.offerId(), r.proposalId(), null, true);
    }

    /**
     * {@code PUT /api/v1/catalog/offers/by-external/{sku}/price}: price (and MOQ) of an existing offer of the acting
     * seller ({@code X-Acting-Company-Id}); unknown SKU → 404 {@code OFFER_UNKNOWN}; malformed body → 400; the
     * margin protection of the UI applies (422 {@code MARGIN_BELOW_MIN}).
     */
    @Transactional
    public ImportResult updatePrice(String externalSku, PriceImport in) {
        UUID seller = Caller.companyId();
        if (in == null || in.price() == null || in.price().isBlank()) {
            throw new BadRequestException("price is required");
        }
        BigDecimal net;
        try {
            net = new BigDecimal(in.price().trim().replace(" ", "").replace(',', '.')).setScale(2, RoundingMode.HALF_UP);
        } catch (NumberFormatException e) {
            throw new BadRequestException("price is not a decimal: " + in.price());
        }
        if (net.signum() <= 0) {
            throw new BadRequestException("price must be > 0");
        }
        if (in.currency() != null && !in.currency().isBlank() && !"PLN".equalsIgnoreCase(in.currency().trim())) {
            throw new BadRequestException("currency must be PLN (prices are kept in PLN, note 35)");
        }
        if (in.moq() != null && in.moq() < 1) {
            throw new BadRequestException("moq must be >= 1");
        }
        String sku = externalSku == null ? "" : externalSku.trim();
        Offer offer = offers.findBySellerCompanyId(seller).stream()
                .filter(o -> o.getSku().equalsIgnoreCase(sku))
                .min(java.util.Comparator.comparing(o -> o.getStatus() == OfferStatus.ARCHIVED))
                .orElseThrow(() -> new NotFoundException("OFFER_UNKNOWN", "No offer of this seller with SKU " + sku));
        if (offer.getStatus() == OfferStatus.ARCHIVED) {
            throw new NotFoundException("OFFER_UNKNOWN", "No offer of this seller with SKU " + sku);
        }
        if (in.moq() != null && offer.getMultiple() > 1 && in.moq() % offer.getMultiple() != 0) {
            throw new BadRequestException("moq must be a multiple of the order multiple " + offer.getMultiple());
        }
        return updateOffer(offer, net, in.moq());
    }

    /**
     * {@code GET /api/v1/catalog/offers/by-external/{sku}}: the acting seller's live offer with this SKU
     * (case-insensitive) — integration resolves ERP {@code Indeks} → offerId for price agreements (note 24 §5.3).
     */
    @Transactional(readOnly = true)
    public OfferRef byExternal(String externalSku) {
        UUID seller = Caller.companyId();
        String sku = externalSku == null ? "" : externalSku.trim();
        Offer o = offers.findBySellerCompanyId(seller).stream()
                .filter(x -> x.getStatus() != OfferStatus.ARCHIVED)
                .filter(x -> x.getSku().equalsIgnoreCase(sku))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("OFFER_UNKNOWN", "No offer of this seller with SKU " + sku));
        String gtin = o.getMasterProductId() == null ? null
                : products.findById(o.getMasterProductId()).map(MasterProduct::getGtin).orElse(null);
        return new OfferRef(o.getId().toString(), o.getSellerCompanyId().toString(), o.getSku(),
                Dec.money(o.getNetPrice()), "PLN", o.getStatus().name(),
                o.getMasterProductId() == null ? null : o.getMasterProductId().toString(), gtin);
    }

    /**
     * {@code GET /api/v1/catalog/offers/by-gtin/{gtin}?sellerId=}: live (non-archived) offers of the master product(s)
     * with this GTIN, optionally of one seller — EDIFACT LIN/PIA lines are matched to an offer by GTIN.
     */
    @Transactional(readOnly = true)
    public List<OfferRef> byGtin(String rawGtin, String sellerId) {
        String gtin = rawGtin == null ? "" : rawGtin.replaceAll("\\s+", "");
        if (!gtin.matches("\\d{8}|\\d{12,14}")) {
            throw new BadRequestException("gtin must have 8, 12, 13 or 14 digits");
        }
        UUID seller = null;
        if (sellerId != null && !sellerId.isBlank()) {
            try {
                seller = UUID.fromString(sellerId.trim());
            } catch (IllegalArgumentException e) {
                throw new BadRequestException("sellerId is not a UUID");
            }
        }
        List<MasterProduct> masters = products.findByGtin(gtin).stream()
                .filter(m -> m.getStatus() != MasterProductStatus.MERGED && m.getStatus() != MasterProductStatus.REJECTED)
                .toList();
        if (masters.isEmpty()) {
            return List.of();
        }
        Map<UUID, MasterProduct> byId = new LinkedHashMap<>();
        masters.forEach(m -> byId.put(m.getId(), m));
        UUID only = seller;
        return offers.findByMasterProductIdIn(byId.keySet()).stream()
                .filter(o -> o.getStatus() != OfferStatus.ARCHIVED)
                .filter(o -> only == null || only.equals(o.getSellerCompanyId()))
                .sorted(java.util.Comparator.comparing(Offer::getSellerCompanyId).thenComparing(Offer::getSku))
                .map(o -> new OfferRef(o.getId().toString(), o.getSellerCompanyId().toString(), o.getSku(),
                        Dec.money(o.getNetPrice()), "PLN", o.getStatus().name(), o.getMasterProductId().toString(),
                        byId.get(o.getMasterProductId()).getGtin()))
                .toList();
    }

    private ImportResult updateOffer(Offer o, BigDecimal net, Integer moq) {
        BigDecimal cost = o.getUnitCost() == null ? BigDecimal.ZERO : o.getUnitCost();
        if (cost.signum() > 0 && BigDecimal.valueOf(OfferViews.marginPct(net, cost)).compareTo(MIN_MARGIN) < 0) {
            BigDecimal minPrice = cost.divide(BigDecimal.ONE.subtract(MIN_MARGIN.movePointLeft(2)), 6, RoundingMode.HALF_UP)
                    .setScale(2, RoundingMode.CEILING);
            Map<String, Object> violation = new LinkedHashMap<>();
            violation.put("offerId", o.getId().toString());
            violation.put("productName", o.getSku());
            violation.put("marginPct", OfferViews.marginPct(net, cost));
            violation.put("minPrice", Dec.money(minPrice));
            throw new ValidationException("MARGIN_BELOW_MIN", JsonText.write(List.of(violation)));
        }
        List<Offer.Tier> tiers = new ArrayList<>();
        tiers.add(new Offer.Tier(1, net));
        o.tiers().stream().filter(t -> t.minQty() > 1 && t.unitPrice().compareTo(net) < 0).forEach(tiers::add);
        o.tiers(tiers);
        o.setNetPrice(net);
        o.setPriceSource("MANUAL");
        o.setPriceMode("manual");
        if (moq != null && moq >= 1) {
            o.setMoq(moq);
        }
        o.setUpdatedAt(clock.instant());
        offers.saveAndFlush(o);
        history.save(new OfferPriceHistory(o.getId(), clock.instant(), net, "MANUAL", "IMPORT", "manual"));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("offerId", o.getId());
        payload.put("masterProductId", o.getMasterProductId());
        payload.put("sellerCompanyId", o.getSellerCompanyId());
        payload.put("status", o.getStatus().name());
        payload.put("netPrice", Dec.money(net));
        payload.put("moq", o.getMoq());
        payload.put("orderMultiple", o.getMultiple());
        payload.put("source", "IMPORT");
        outbox.write("Offer", o.getId(), props.topics().events(), "OfferUpserted", payload);
        return new ImportResult("UPDATED", o.getId().toString(), o.getId().toString(), null, null, false);
    }

    /** Goods receipt row → PZ draft (the warehouse checks and posts it). */
    @Transactional
    public ImportResult receipt(ReceiptImport in) {
        UUID seller = Caller.companyId();
        if (in.type() != null && !"PZ".equalsIgnoreCase(in.type())) {
            throw invalid("type", "IMPORT_DOCUMENT_TYPE_UNSUPPORTED", "Only PZ receipts can be imported");
        }
        Map<String, String> f = new LinkedHashMap<>();
        (in.fields() == null ? Map.<String, String>of() : in.fields()).forEach((k, v) -> f.put(k.toLowerCase(), v));
        String gtin = first(f, "gtin", "ean");
        String sku = first(f, "externalsku", "sku", "indeks", "index");
        Offer offer = offers.findBySellerCompanyId(seller).stream()
                .filter(o -> o.getStatus() != OfferStatus.ARCHIVED)
                .filter(o -> sku != null && o.getSku().equalsIgnoreCase(sku)
                        || gtin != null && products.findById(o.getMasterProductId())
                        .map(mp -> gtin.equals(mp.getGtin())).orElse(false))
                .findFirst()
                .orElseThrow(() -> invalid("gtin", "IMPORT_OFFER_UNKNOWN", "No offer of this seller for GTIN/SKU " + (gtin != null ? gtin : sku)));
        Warehouse wh = resolveWarehouse(seller, first(f, "warehousecode", "warehouse", "magazyn"))
                .or(() -> warehouses.findByOwnerCompanyIdAndActiveTrue(seller).stream().findFirst())
                .orElseThrow(() -> invalid("warehouse", "WAREHOUSE_UNKNOWN", "Seller has no warehouse"));
        int qty;
        try {
            qty = Integer.parseInt(Optional.ofNullable(first(f, "quantity", "qty", "ilosc", "ilość")).orElse("").trim());
        } catch (NumberFormatException e) {
            throw invalid("quantity", "IMPORT_QUANTITY_INVALID", "quantity must be an integer > 0");
        }
        if (qty <= 0) {
            throw invalid("quantity", "IMPORT_QUANTITY_INVALID", "quantity must be an integer > 0");
        }
        String batch = Optional.ofNullable(first(f, "batchno", "batch", "partia", "lot"))
                .orElse("IMP-" + (in.externalRef() == null ? UUID.randomUUID().toString().substring(0, 8) : in.externalRef()));
        String expiryRaw = first(f, "expiresat", "expiry", "data_waznosci", "termin");
        LocalDate expiry = expiryRaw == null ? null : LocalDate.parse(expiryRaw.trim());
        String costRaw = first(f, "unitcost", "cena", "cena_netto", "cost");
        BigDecimal cost = costRaw == null ? offer.getUnitCost() : Dec.parse(costRaw, "unitCost");
        InitialStockPort port = receipts.getIfAvailable();
        if (port == null) {
            throw new ValidationException("IMPORT_RECEIPTS_UNAVAILABLE", "Receipts are not supported");
        }
        String number = port.createReceiptDraft(seller, offer.getId(), wh.getId(), qty, batch, expiry,
                first(f, "location", "lokalizacja"), cost);
        return new ImportResult("CREATED", number, offer.getId().toString(), null, number, true);
    }

    private Optional<Warehouse> resolveWarehouse(UUID seller, String code) {
        if (code == null || code.isBlank()) {
            return Optional.empty();
        }
        Optional<Warehouse> wh = warehouses.findByOwnerCompanyIdAndCode(seller, code.trim().toUpperCase());
        if (wh.isEmpty()) {
            throw invalid("warehouseCode", "WAREHOUSE_UNKNOWN", "Unknown warehouse code " + code);
        }
        return wh;
    }

    private static String first(Map<String, String> f, String... keys) {
        for (String k : keys) {
            String v = f.get(k);
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return null;
    }

    private static ValidationException invalid(String field, String code, String message) {
        return new ValidationException(code, message, List.of(new FieldViolation(field, code, message)));
    }

}
