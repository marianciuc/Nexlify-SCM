package com.marianciuc.nexifly.inventory.moderation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.inventory.catalog.Category;
import com.marianciuc.nexifly.inventory.catalog.CategoryTree;
import com.marianciuc.nexifly.inventory.catalog.MasterPackagingService;
import com.marianciuc.nexifly.inventory.catalog.MasterProduct;
import com.marianciuc.nexifly.inventory.catalog.MasterProductHistory;
import com.marianciuc.nexifly.inventory.catalog.MasterProductHistoryRepository;
import com.marianciuc.nexifly.inventory.catalog.MasterProductRepository;
import com.marianciuc.nexifly.inventory.catalog.MasterProductStatus;
import com.marianciuc.nexifly.inventory.catalog.Offer;
import com.marianciuc.nexifly.inventory.catalog.OfferPriceHistory;
import com.marianciuc.nexifly.inventory.catalog.OfferPriceHistoryRepository;
import com.marianciuc.nexifly.inventory.catalog.OfferRepository;
import com.marianciuc.nexifly.inventory.catalog.OfferStatus;
import com.marianciuc.nexifly.inventory.catalog.SellerProfile;
import com.marianciuc.nexifly.inventory.catalog.SellerProfileRepository;
import com.marianciuc.nexifly.inventory.catalog.dto.SellerDtos;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.common.JsonText;
import com.marianciuc.nexifly.inventory.config.InventoryProperties;
import com.marianciuc.nexifly.inventory.plan.EntitlementsProjection;
import com.marianciuc.nexifly.inventory.product.Product;
import com.marianciuc.nexifly.inventory.product.ProductDtos.ProductInput;
import com.marianciuc.nexifly.inventory.product.ProductService;
import com.marianciuc.nexifly.inventory.stock.InitialStockPort;
import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * SCR-211 "Wyślij" (vault 33 §4, flow 47 §2): a new-product proposal ({@code POST /catalog/proposals}) or an offer on
 * an existing master product ({@code POST /seller/offers}). Both create the seller's offer with the server-computed
 * price, a price-history row, a proposal record and (optionally) a PZ draft for the initial stock.
 */
@Service
public class ProposalSubmitService {

    private static final Set<String> BATCH_POLICIES = Set.of("FEFO", "FIFO", "LIFO");

    private final MasterProductRepository products;
    private final MasterProductHistoryRepository productHistory;
    private final OfferRepository offers;
    private final OfferPriceHistoryRepository priceHistory;
    private final ProductProposalRepository proposals;
    private final DuplicatePairRepository pairs;
    private final SellerProfileRepository sellers;
    private final CategoryTree categoryTree;
    private final MatchingEngine matching;
    private final MasterMerger merger;
    private final ModerationEvents events;
    private final ObjectProvider<InitialStockPort> initialStock;
    private final Clock clock;
    private final Duration provisionalTtl;
    private final EntityManager em;
    private final MasterPackagingService packaging;
    private final EntitlementsProjection entitlements;
    private final ProductService productService;

    public ProposalSubmitService(MasterProductRepository products, MasterProductHistoryRepository productHistory,
                                 OfferRepository offers, OfferPriceHistoryRepository priceHistory,
                                 ProductProposalRepository proposals, DuplicatePairRepository pairs,
                                 SellerProfileRepository sellers, CategoryTree categoryTree, MatchingEngine matching,
                                 MasterMerger merger, ModerationEvents events,
                                 ObjectProvider<InitialStockPort> initialStock, Clock clock,
                                 InventoryProperties properties, EntityManager em, MasterPackagingService packaging,
                                 EntitlementsProjection entitlements, ProductService productService) {
        this.productService = productService;
        this.em = em;
        this.packaging = packaging;
        this.entitlements = entitlements;
        this.products = products;
        this.productHistory = productHistory;
        this.offers = offers;
        this.priceHistory = priceHistory;
        this.proposals = proposals;
        this.pairs = pairs;
        this.sellers = sellers;
        this.categoryTree = categoryTree;
        this.matching = matching;
        this.merger = merger;
        this.events = events;
        this.initialStock = initialStock;
        this.clock = clock;
        this.provisionalTtl = Duration.ofDays(properties.provisionalTtlDays());
    }

    // ------------------------------------------------------------------ proposal (new master product)

    @Transactional
    public SellerDtos.SubmitNewProductResult submitProposal(SellerDtos.NewProductDraft draft) {
        UUID seller = Caller.companyId();
        entitlements.requireMarket(seller);
        Instant now = clock.instant();
        SellerDtos.DraftProduct product = draft == null ? null : draft.product();
        if (product == null || product.name() == null || product.name().isBlank()) {
            throw new ValidationException("PROPOSAL_NAME_REQUIRED", "product.name is required");
        }
        String gtin = Gtin.normalize(product.gtin());
        if (!Gtin.isValid(gtin)) {
            throw new ValidationException("GTIN_INVALID", "GTIN check digit is invalid: " + gtin);
        }
        Optional<MasterProduct> sameGtin = products.findFirstByGtinAndStatusIn(gtin, MatchingEngine.LIVE);
        if (sameGtin.isPresent()) {
            throw new ConflictException("GTIN_EXISTS", "GTIN exists: " + sameGtin.get().getId());
        }
        Map<String, Category> cats = categoryTree.all();
        Category category = CategoryTree.resolve(cats, product.category());
        if (category == null) {
            throw new ValidationException("CATALOG_CATEGORY_UNKNOWN", "Unknown category: " + product.category());
        }
        SellerDtos.DraftOffer offerDraft = requireOffer(draft);
        OfferDraftPricing.Priced priced = OfferDraftPricing.price(draft.price());
        Offer reusable = skuOwner(seller, offerDraft.sku().trim())
                .map(o -> reusableForResubmission(o, offerDraft.sku()))
                .orElse(null);
        UUID offerId = offerId(seller, reusable, offerDraft.sku().trim());
        String name = product.name().trim();
        OfferDraftPricing.checkMargin(offerId.toString(), name, priced);

        SellerDtos.DraftAttributes attrs = product.attributes();
        BigDecimal capacity = attrs == null ? null : Similarity.capacityLitres(attrs.capacity());
        BigDecimal ph = attrs == null ? null : Similarity.decimalOrNull(attrs.ph());
        Similarity.Features features = new Similarity.Features(name, product.brand(),
                CategoryTree.pathIds(cats, category.getId()), capacity, ph);
        List<ProductProposal.Candidate> candidates = matching.candidates(features, null, 10);
        double best = candidates.isEmpty() ? 0 : candidates.getFirst().similarity();
        ProposalStatus outcome = best >= Similarity.REVIEW ? ProposalStatus.IN_REVIEW
                : ProposalStatus.PROVISIONAL_CREATED;
        boolean provisional = outcome == ProposalStatus.PROVISIONAL_CREATED;
        String sellerName = sellers.findById(seller).map(SellerProfile::getName).orElse(Caller.actor());

        MasterProduct master = new MasterProduct();
        master.setId(UUID.randomUUID());
        master.rename(name);
        master.setGtin(gtin);
        master.setBrand(product.brand() == null ? "" : product.brand().trim());
        master.setCategoryId(category.getId());
        master.setStatus(MasterProductStatus.PROVISIONAL);
        master.setProvisionalUntil(provisional ? now.plus(provisionalTtl) : null);
        master.setUnit(blankTo(product.unit(), "szt."));
        master.attributes(masterAttributes(attrs, capacity));
        master.params(params(attrs, capacity, product));
        master.setVolumeL(capacity);
        BigDecimal weight = Similarity.decimalOrNull(product.grossWeightKg());
        master.setWeightKg(weight == null ? BigDecimal.ZERO : weight);
        master.setPallet(product.perPallet() != null && product.perPallet() > 0 ? product.perPallet() + " szt." : "");
        master.setPhotos(product.photos() == null ? 0 : product.photos().size());
        master.setVerified(false);
        master.setCreatedByCompany(seller);
        master.setCreatedAt(now);
        master.setUpdatedAt(now);
        em.persist(master);
        productHistory.save(new MasterProductHistory(master.getId(), "CREATED", null, now, sellerName));

        Product stocked = productFor(seller, offerId, offerDraft, master, product);
        Offer offer = reusable != null ? reusable : newOffer(offerId, seller, now);
        fillOffer(offer, master, offerDraft, priced, stocked, productService.unitLabel(stocked.getBaseUnit()), now);
        offer.setStatus(provisional ? OfferStatus.ACTIVE : OfferStatus.DRAFT);
        if (reusable == null) {
            em.persist(offer);
        }
        em.flush();
        productService.announce(seller, offerId);
        packaging.adoptFromOffer(master, offer);
        priceHistory.save(new OfferPriceHistory(offer.getId(), now, priced.netPrice(), priced.priceSource(),
                Caller.actor(), "created"));

        ProductProposal p = new ProductProposal();
        p.setId(UUID.randomUUID());
        p.setProposerCompanyId(seller);
        p.setProposerUserId(Caller.userIdOrNull());
        p.setSource(ProductProposal.SOURCE_PROPOSAL);
        p.setStatus(outcome.name());
        p.setName(name);
        p.setGtin(gtin);
        p.setBrand(master.getBrand());
        p.setCategoryId(category.getId());
        p.setUnit(master.getUnit());
        p.setPalletQty(product.perPallet() == null ? 0 : product.perPallet());
        p.setSdsAttached(attrs != null && "attached".equalsIgnoreCase(attrs.sds()));
        p.setVolumeL(plain(capacity));
        p.setPh(plain(ph));
        p.setWeightKg(plain(weight));
        p.photos(product.photos() == null ? List.of() : product.photos().stream()
                .map(ph1 -> new ProductProposal.PhotoRef(ph1.name(),
                        BigDecimal.valueOf(ph1.size()).divide(BigDecimal.valueOf(1_048_576), 1, RoundingMode.HALF_UP)
                                .toPlainString()))
                .toList());
        p.setPayload(JsonText.write(draft));
        p.setMatchScore(BigDecimal.valueOf(best));
        p.candidates(candidates);
        p.setMasterProductId(master.getId());
        p.setOfferId(offer.getId());
        p.setSubmittedAt(now);
        p.setSlaDueAt(Sla.dueAt(now));
        p.setCreatedAt(now);
        p.setUpdatedAt(now);
        p.addHistory(now, "submitted", null);
        p.addHistory(now, provisional ? "provisional" : "review", null);
        em.persist(p);

        if (provisional && best >= Similarity.PAIR && !candidates.isEmpty()) {
            UUID candidateId = UUID.fromString(candidates.getFirst().productId());
            registerPair(candidateId, master, best, cats, now);
        }

        events.productProposed(p);
        events.masterUpserted(master);
        events.offerUpserted(offer);
        if (provisional) {
            events.proposalDecided(p, ProposalStatus.PROVISIONAL_CREATED.name());
        }
        String receipt = initialReceipt(seller, offer, draft.stock(), offerDraft, priced.unitCost());
        return new SellerDtos.SubmitNewProductResult(outcome.name(), p.getId().toString(), offer.getId().toString(),
                receipt);
    }

    // ------------------------------------------------------------------ offer on an existing master product

    @Transactional
    public SellerDtos.SubmitNewProductResult submitOffer(SellerDtos.NewProductDraft draft) {
        UUID seller = Caller.companyId();
        entitlements.requireMarket(seller);
        Instant now = clock.instant();
        SellerDtos.CatalogProduct ref = draft == null ? null : draft.masterProduct();
        if (ref == null || ref.id() == null || ref.id().isBlank()) {
            throw new ValidationException("OFFER_MASTER_REQUIRED", "masterProduct.id is required");
        }
        UUID requested = Ids.uuidOrNull(ref.id());
        if (requested == null || products.findById(requested).isEmpty()) {
            throw new NotFoundException("Master product not found");
        }
        MasterProduct master = merger.resolveTarget(requested, null);
        if (master.getStatus() == MasterProductStatus.DISCONTINUED) {
            throw new ConflictException("CATALOG_PRODUCT_DISCONTINUED", "No new offers on a discontinued product");
        }
        if (!MatchingEngine.MATCHABLE.contains(master.getStatus())) {
            throw new ConflictException("CATALOG_PRODUCT_NOT_LIVE", "Product is " + master.getStatus());
        }
        UUID masterId = master.getId();
        boolean exists = offers.findByMasterProductId(masterId).stream()
                .anyMatch(o -> o.getSellerCompanyId().equals(seller) && o.getStatus() != OfferStatus.ARCHIVED);
        if (exists) {
            throw new ConflictException("OFFER_EXISTS", "Offer exists for master product " + masterId);
        }
        SellerDtos.DraftOffer offerDraft = requireOffer(draft);
        // an ARCHIVED offer of the same SKU is the product's earlier publication: the row is revived, not duplicated
        Offer reusable = skuOwner(seller, offerDraft.sku().trim()).map(o -> {
            if (o.getStatus() != OfferStatus.ARCHIVED) {
                throw new ConflictException("OFFER_SKU_EXISTS", "SKU already used: " + offerDraft.sku());
            }
            return o;
        }).orElse(null);
        OfferDraftPricing.Priced priced = OfferDraftPricing.price(draft.price());
        UUID offerId = offerId(seller, reusable, offerDraft.sku().trim());
        OfferDraftPricing.checkMargin(offerId.toString(), master.getName(), priced);

        Product stocked = productFor(seller, offerId, offerDraft, master, draft.product());
        Offer offer = reusable != null ? reusable : newOffer(offerId, seller, now);
        fillOffer(offer, master, offerDraft, priced, stocked, productService.unitLabel(stocked.getBaseUnit()), now);
        offer.setStatus(OfferStatus.ACTIVE);
        if (reusable == null) {
            em.persist(offer);
        }
        em.flush();
        productService.announce(seller, offerId);
        packaging.adoptFromOffer(master, offer);
        priceHistory.save(new OfferPriceHistory(offer.getId(), now, priced.netPrice(), priced.priceSource(),
                Caller.actor(), "created"));

        ProductProposal p = new ProductProposal();
        p.setId(UUID.randomUUID());
        p.setProposerCompanyId(seller);
        p.setProposerUserId(Caller.userIdOrNull());
        p.setSource(ProductProposal.SOURCE_OFFER);
        p.setStatus(ProposalStatus.LINKED.name());
        p.setName(master.getName());
        p.setGtin(master.getGtin());
        p.setBrand(master.getBrand());
        p.setCategoryId(master.getCategoryId());
        p.setUnit(master.getUnit());
        p.setMatchScore(BigDecimal.ONE);
        p.candidates(List.of(new ProductProposal.Candidate(masterId.toString(), 1)));
        p.setMasterProductId(masterId);
        p.setResultingMasterId(masterId);
        p.setOfferId(offer.getId());
        p.setPayload(JsonText.write(draft));
        p.setSubmittedAt(now);
        p.setSlaDueAt(now);
        p.setDecidedAt(now);
        p.setDecidedBy("SYSTEM");
        p.setCreatedAt(now);
        p.setUpdatedAt(now);
        p.addHistory(now, "submitted", null);
        p.addHistory(now, "autoLinked", master.getName());
        em.persist(p);

        events.offerUpserted(offer);
        events.proposalDecided(p, ProposalStatus.AUTO_LINKED.name());
        String receipt = initialReceipt(seller, offer, draft.stock(), offerDraft, priced.unitCost());
        return new SellerDtos.SubmitNewProductResult("AUTO_LINKED", p.getId().toString(), offer.getId().toString(),
                receipt);
    }

    // ------------------------------------------------------------------ helpers

    private SellerDtos.DraftOffer requireOffer(SellerDtos.NewProductDraft draft) {
        SellerDtos.DraftOffer o = draft.offer();
        if (o == null || o.sku() == null || o.sku().isBlank()) {
            throw new ValidationException("OFFER_SKU_REQUIRED", "offer.sku is required");
        }
        if (o.sku().trim().length() > 64) {
            throw new ValidationException("OFFER_SKU_INVALID", "offer.sku is longer than 64 characters");
        }
        int moq = o.moq() == null ? 1 : o.moq();
        int multiple = o.multiple() == null ? 1 : o.multiple();
        if (moq < 1 || multiple < 1) {
            throw new ValidationException("OFFER_QTY_RULE", "moq and multiple must be ≥ 1");
        }
        if (o.batchPolicy() != null && !BATCH_POLICIES.contains(o.batchPolicy())) {
            throw new ValidationException("OFFER_BATCH_POLICY_INVALID", "batchPolicy: FEFO | FIFO | LIFO");
        }
        return o;
    }

    private Optional<Offer> skuOwner(UUID seller, String sku) {
        return offers.findBySellerCompanyId(seller).stream().filter(o -> o.getSku().equalsIgnoreCase(sku)).findFirst();
    }

    /** "Popraw i wyślij ponownie": the seller's non-active offer left on a REJECTED card may be re-used. */
    private Offer reusableForResubmission(Offer existing, String sku) {
        MasterProduct mp = products.findById(existing.getMasterProductId()).orElse(null);
        boolean reusable = mp != null && mp.getStatus() == MasterProductStatus.REJECTED
                && existing.getStatus() != OfferStatus.ACTIVE;
        if (!reusable) {
            throw new ConflictException("OFFER_SKU_EXISTS", "SKU already used: " + sku);
        }
        return existing;
    }

    /**
     * The id of the offer to write: the reused row, else the id of the company's product with this SKU (an unpublished
     * product is adopted: the offer takes its id), else a new one.
     */
    private UUID offerId(UUID seller, Offer reusable, String sku) {
        if (reusable != null) {
            return reusable.getId();
        }
        return productService.findBySku(seller, sku).map(Product::getId).orElseGet(UUID::randomUUID);
    }

    /**
     * The product behind the offer: the existing one (its values win), else a new one created from the card the
     * seller filled in. Explicit, so the offer never has to rely on the database trigger.
     */
    private Product productFor(UUID seller, UUID offerId, SellerDtos.DraftOffer d, MasterProduct master,
                               SellerDtos.DraftProduct draftProduct) {
        Optional<Product> existing = productService.find(seller, offerId);
        if (existing.isPresent()) {
            return existing.get();
        }
        String sku = d.sku().trim();
        Product created = productService.ensureForOffer(seller, offerId, sku, master.getName(), master.getGtin(),
                master.getUnit());
        BigDecimal gross = draftProduct == null ? null : Similarity.decimalOrNull(draftProduct.grossWeightKg());
        String dims = draftProduct == null || draftProduct.dimensionsMm() == null ? null
                : draftProduct.dimensionsMm().length() > 64 ? draftProduct.dimensionsMm().substring(0, 64)
                : draftProduct.dimensionsMm();
        return productService.update(offerId, new ProductInput(sku, master.getName(), master.getGtin(), null,
                master.getBrand(), master.getCategoryId(), created.getBaseUnit(), created.getVatRate(),
                d.batchPolicy() == null ? "FEFO" : d.batchPolicy(), created.getMinShelfDays(), master.getWeightKg(),
                gross, dims));
    }

    private static Offer newOffer(UUID id, UUID seller, Instant now) {
        Offer offer = new Offer();
        offer.setId(id);
        offer.setSellerCompanyId(seller);
        offer.setCreatedAt(now);
        return offer;
    }

    /** Market columns come from the draft; the columns the product owns are mirrored from it (one writer). */
    private static void fillOffer(Offer offer, MasterProduct master, SellerDtos.DraftOffer d,
                                  OfferDraftPricing.Priced priced, Product product, String unitLabel, Instant now) {
        offer.setMasterProductId(master.getId());
        offer.setSku(product.getSku());
        offer.setUnit(unitLabel);
        offer.setNetPrice(priced.netPrice());
        offer.setUnitCost(priced.unitCost());
        offer.setPriceSource(priced.priceSource());
        offer.setPriceMode(priced.priceMode());
        offer.tiers(priced.tiers());
        offer.setMoq(d.moq() == null ? 1 : d.moq());
        offer.setMultiple(d.multiple() == null ? 1 : d.multiple());
        offer.setBatchPolicy(product.getBatchPolicy());
        offer.setMinShelfDays(product.getMinShelfDays());
        offer.setWeightKg(product.getWeightKg());
        offer.setGrossWeightKg(product.getGrossWeightKg());
        offer.setDimensionsMm(product.getDimensionsMm());
        offer.attributes(master.attributes());
        offer.setUpdatedAt(now);
    }

    private void registerPair(UUID candidateId, MasterProduct created, double score, Map<String, Category> cats,
                              Instant now) {
        if (pairs.existsPair(candidateId, created.getId())) {
            return;
        }
        MasterProduct a = products.findById(candidateId).orElse(null);
        if (a == null) {
            return;
        }
        DuplicatePair pair = new DuplicatePair();
        pair.setId(UUID.randomUUID());
        pair.setProductAId(a.getId());
        pair.setProductBId(created.getId());
        pair.setScore(BigDecimal.valueOf(score));
        pair.setStatus("PENDING");
        pair.setCategoryId(CategoryTree.topId(cats, a.getCategoryId()));
        pair.setDetectedAt(now);
        em.persist(pair);
    }

    private String initialReceipt(UUID seller, Offer offer, SellerDtos.DraftStock stock, SellerDtos.DraftOffer d,
                                  BigDecimal unitCost) {
        if (stock == null || Boolean.TRUE.equals(stock.later()) || stock.quantity() == null || stock.quantity() <= 0) {
            return null;
        }
        InitialStockPort port = initialStock.getIfAvailable();
        if (port == null) {
            return null;
        }
        UUID warehouse = Ids.uuidOrNull(blankTo(stock.warehouseId(), d.warehouseId()));
        if (warehouse == null) {
            throw new ValidationException("WAREHOUSE_REQUIRED", "stock.warehouseId is required");
        }
        LocalDate expiry;
        try {
            expiry = stock.expiry() == null || stock.expiry().isBlank() ? null : LocalDate.parse(stock.expiry());
        } catch (DateTimeParseException e) {
            throw new ValidationException("INVENTORY_INVALID_DATE", "stock.expiry must be YYYY-MM-DD");
        }
        return port.createReceiptDraft(seller, offer.getId(), warehouse, stock.quantity(), stock.batch(), expiry,
                stock.location(), unitCost);
    }

    private static Map<String, String> masterAttributes(SellerDtos.DraftAttributes a, BigDecimal capacity) {
        Map<String, String> m = new LinkedHashMap<>();
        if (a == null) {
            return m;
        }
        if (capacity != null) {
            m.put("capacity", plain(capacity).replace('.', ',') + " l");
        }
        putIf(m, "ph", a.ph());
        putIf(m, "adrClass", a.adrClass());
        putIf(m, "sds", a.sds());
        return m;
    }

    private static List<MasterProduct.Param> params(SellerDtos.DraftAttributes a, BigDecimal capacity,
                                                    SellerDtos.DraftProduct p) {
        List<MasterProduct.Param> params = new ArrayList<>();
        if (capacity != null) {
            params.add(new MasterProduct.Param("Pojemność", plain(capacity).replace('.', ',') + " l"));
        }
        if (a != null && a.ph() != null && !a.ph().isBlank()) {
            params.add(new MasterProduct.Param("pH", a.ph()));
        }
        if (p.grossWeightKg() != null && !p.grossWeightKg().isBlank()) {
            params.add(new MasterProduct.Param("Waga brutto", p.grossWeightKg() + " kg"));
        }
        if (p.dimensionsMm() != null && !p.dimensionsMm().isBlank()) {
            params.add(new MasterProduct.Param("Wymiary", p.dimensionsMm() + " mm"));
        }
        return params;
    }

    private static void putIf(Map<String, String> m, String key, String value) {
        if (value != null && !value.isBlank()) {
            m.put(key, value.trim());
        }
    }

    static String plain(BigDecimal v) {
        if (v == null) {
            return null;
        }
        BigDecimal s = v.stripTrailingZeros();
        return (s.scale() < 0 ? s.setScale(0) : s).toPlainString();
    }

    private static String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }
}
