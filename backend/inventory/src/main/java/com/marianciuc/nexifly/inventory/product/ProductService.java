package com.marianciuc.nexifly.inventory.product;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.config.InventoryProperties;
import com.marianciuc.nexifly.inventory.product.ProductDtos.ProductInput;
import com.marianciuc.nexifly.inventory.product.ProductDtos.ProductView;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Company products (WS-1). The product id equals the company's offer id when there is one; market data stays on
 * {@code offers}, which keeps a mirror of the shared columns written only by {@link #mirrorToOffer}.
 * {@code offers} and {@code batches} are reached through SQL so the package depends on nothing but common/config.
 */
@Service
public class ProductService {

    public static final String PRODUCT_UPSERTED = "ProductUpserted";

    private static final Set<String> VAT_RATES = Set.of("23", "8", "5", "0", "ZW");
    private static final Set<String> BATCH_POLICIES = Set.of("FEFO", "FIFO", "LIFO");

    private final ProductRepository products;
    private final NamedParameterJdbcTemplate jdbc;
    private final OutboxWriter outbox;
    private final InventoryProperties props;
    private final Clock clock;

    public ProductService(ProductRepository products, NamedParameterJdbcTemplate jdbc, OutboxWriter outbox,
                          InventoryProperties props, Clock clock) {
        this.products = products;
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.props = props;
        this.clock = clock;
    }

    private jakarta.persistence.EntityManager entityManager;

    // Setter injection keeps the constructor above unchanged (the ArchUnit freeze store records it).
    @org.springframework.beans.factory.annotation.Autowired
    void setEntityManager(jakarta.persistence.EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** Republishes the live offer of a product (port implemented in {@code pricing}; keeps this package acyclic). */
    private OfferEvents offerEvents;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setOfferEvents(OfferEvents offerEvents) {
        this.offerEvents = offerEvents;
    }

    @Transactional
    public Product create(ProductInput in) {
        Product p = new Product();
        p.setId(UUID.randomUUID());
        p.setCompanyId(Caller.companyId());
        p.setCreatedAt(clock.instant());
        apply(p, in, true);
        return save(p);
    }

    /**
     * Creates many products whose inputs the caller has already validated (the opening-stock import: unique SKUs, valid
     * GTINs, known units and VAT rates, none of them has an offer). One batched save and one flush instead of a flush
     * and six queries per product; each product still emits the same {@code ProductUpserted}. The database
     * constraints stay the last line of defence.
     *
     * <p><b>Warning:</b> this CLEARS the persistence context of the current transaction after writing (so that the
     * later queries of a large import do not dirty-check thousands of managed entities): every entity the caller
     * loaded before is detached, and the returned products are detached too. It is public only because the importer
     * lives in another package; it is not a general-purpose create.
     */
    @Transactional
    public List<Product> createPrevalidated(List<ProductInput> inputs) {
        UUID company = Caller.companyId();
        List<Product> created = new java.util.ArrayList<>(inputs.size());
        for (ProductInput in : inputs) {
            Product p = new Product();
            p.setId(UUID.randomUUID());
            p.setCompanyId(company);
            p.setCreatedAt(clock.instant());
            p.setUpdatedAt(p.getCreatedAt());
            p.setSku(in.sku().trim());
            p.setName(in.name().trim());
            p.setGtin(in.gtin() == null || in.gtin().isBlank() ? null : in.gtin().trim());
            p.setGroupName(in.groupName() == null ? "" : in.groupName().trim());
            p.setBaseUnit(in.baseUnit() == null || in.baseUnit().isBlank()
                    ? "szt" : in.baseUnit().trim().toLowerCase(Locale.ROOT));
            p.setVatRate(in.vatRate() == null || in.vatRate().isBlank()
                    ? "23" : in.vatRate().trim().toUpperCase(Locale.ROOT));
            created.add(p);
        }
        try {
            created.forEach(entityManager::persist); // a real INSERT: saveAll would merge (SELECT first) on an assigned id
            entityManager.flush();
        } catch (DataIntegrityViolationException | jakarta.persistence.PersistenceException e) {
            if (e.getMessage() != null && e.getMessage().contains("uq_products_company_sku")) {
                throw new ConflictException("PRODUCT_SKU_EXISTS", "A SKU of the file is already used");
            }
            throw e;
        }
        created.forEach(p -> emit(p, null));
        // The rows are written; keeping thousands of managed entities would make every later query of this
        // transaction dirty-check all of them (the 3000-row import took 98 s, quadratic in the file size).
        entityManager.clear();
        return created;
    }

    @Transactional
    public Product update(UUID id, ProductInput in) {
        Product p = require(Caller.companyId(), id);
        String oldUnit = p.getBaseUnit();
        String oldSku = p.getSku();
        if (!unitOf(in).equals(oldUnit)) {
            // a receipt takes this row FOR SHARE before it creates a batch: no stock can appear after the check
            lockRow(id, p.getCompanyId());
        }
        apply(p, in, false);
        Product saved = save(p);
        mirrorToOffer(saved, !saved.getBaseUnit().equals(oldUnit));
        if (!saved.getSku().equals(oldSku) && offerEvents != null) {
            offerEvents.republish(saved.getId()); // the mirrored offers.sku changed
        }
        return saved;
    }

    private void lockRow(UUID id, UUID company) {
        jdbc.queryForList("SELECT id FROM products WHERE id = :id AND company_id = :company FOR UPDATE",
                new MapSqlParameterSource("id", id).addValue("company", company), UUID.class);
    }

    private static String unitOf(ProductInput in) {
        return in.baseUnit() == null || in.baseUnit().isBlank() ? "szt" : in.baseUnit().trim().toLowerCase(Locale.ROOT);
    }

    /** True when the product has (had) stock: a batch row, or a line of a posted document. */
    private boolean hasStockHistory(UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM batches WHERE offer_id = :id)
                    OR EXISTS (SELECT 1 FROM stock_document_lines l JOIN stock_documents d ON d.id = l.document_id
                               WHERE l.offer_id = :id AND d.status = 'POSTED')""",
                new MapSqlParameterSource("id", id), Boolean.class));
    }

    /**
     * Archives a product that has no stock. The product row is locked {@code FOR UPDATE} first: a receipt takes the
     * same row {@code FOR SHARE} before it creates a batch, so stock cannot appear between the check and the update.
     */
    @Transactional
    public void archive(UUID id) {
        UUID company = Caller.companyId();
        List<UUID> locked = jdbc.queryForList(
                "SELECT id FROM products WHERE id = :id AND company_id = :company FOR UPDATE",
                new MapSqlParameterSource().addValue("id", id).addValue("company", company), UUID.class);
        if (locked.isEmpty()) {
            throw notFound();
        }
        Long onHand = jdbc.queryForObject("SELECT COALESCE(SUM(on_hand), 0) FROM batches WHERE offer_id = :id",
                new MapSqlParameterSource("id", id), Long.class);
        if (onHand != null && onHand > 0) {
            throw new ConflictException("PRODUCT_HAS_STOCK", "Product still has stock on hand: " + onHand);
        }
        Product p = require(company, id);
        if (Product.ARCHIVED.equals(p.getStatus())) {
            return;
        }
        Long inTransit = jdbc.queryForObject(
                "SELECT COUNT(*) FROM stock_transfers WHERE offer_id = :id AND status = 'IN_TRANSIT'",
                new MapSqlParameterSource("id", id), Long.class);
        if (inTransit != null && inTransit > 0) {
            throw new ConflictException("PRODUCT_HAS_STOCK", "Product is on its way between warehouses ("
                    + inTransit + " transfer(s) in transit)");
        }
        String offer = jdbc.query("SELECT status FROM offers WHERE id = :id", new MapSqlParameterSource("id", id),
                rs -> rs.next() ? rs.getString(1) : null);
        if (offer != null && !"ARCHIVED".equals(offer)) {
            throw new ConflictException("PRODUCT_PUBLISHED",
                    "Product has a live offer (" + offer + "); archive the offer first");
        }
        p.setStatus(Product.ARCHIVED);
        save(p);
    }

    /** Brings an archived product back to ACTIVE (same event as an update). */
    @Transactional
    public void restore(UUID id) {
        UUID company = Caller.companyId();
        lockRow(id, company);
        Product p = require(company, id);
        if (Product.ACTIVE.equals(p.getStatus())) {
            return;
        }
        if (p.getGtin() != null && products.existsByCompanyIdAndGtinAndStatusAndIdNot(company, p.getGtin(),
                Product.ACTIVE, id)) {
            throw new ConflictException("PRODUCT_GTIN_EXISTS", "GTIN already used by an active product: " + p.getGtin());
        }
        p.setStatus(Product.ACTIVE);
        save(p);
    }

    @Transactional(readOnly = true)
    public Product require(UUID companyId, UUID id) {
        return products.findByIdAndCompanyId(id, companyId).orElseThrow(ProductService::notFound);
    }

    @Transactional(readOnly = true)
    public Page<Product> search(UUID companyId, String q, String status, Pageable pageable) {
        String wanted = status == null ? "" : status.trim().toUpperCase(Locale.ROOT);
        if (!wanted.isEmpty() && !Product.ACTIVE.equals(wanted) && !Product.ARCHIVED.equals(wanted)) {
            throw new BadRequestException("status must be ACTIVE or ARCHIVED");
        }
        String needle = q == null ? "" : q.trim().toLowerCase(Locale.ROOT)
                .replace("!", "!!").replace("%", "!%").replace("_", "!_");
        return products.search(companyId, "%" + needle + "%", wanted, pageable);
    }

    /**
     * The product with this id, created from the offer's data when it does not exist yet (offers created by older
     * code paths). The base unit follows the migration rule: the unit text without a trailing dot, when it is a
     * dictionary code, otherwise {@code szt}.
     */
    @Transactional
    public Product ensureForOffer(UUID companyId, UUID id, String sku, String name, String gtin, String unitText) {
        if (sku == null || sku.isBlank()) {
            throw new BadRequestException("sku is required");
        }
        if (name == null || name.isBlank()) {
            throw new BadRequestException("name is required");
        }
        var existing = products.findById(id);
        if (existing.isPresent()) {
            if (!existing.get().getCompanyId().equals(companyId)) {
                throw notFound();
            }
            return existing.get();
        }
        Product p = new Product();
        p.setId(id);
        p.setCompanyId(companyId);
        p.setSku(sku);
        p.setName(name);
        p.setGtin(gtin == null || gtin.isBlank() ? null : gtin.trim());
        p.setBaseUnit(jdbc.queryForObject("SELECT product_unit_code(:unit)",
                new MapSqlParameterSource("unit", unitText), String.class));
        p.setCreatedAt(clock.instant());
        p.setUpdatedAt(clock.instant());
        products.saveAndFlush(p);
        emit(p);
        return p;
    }

    /**
     * Legacy offer creation (proposal, offer on a master, ERP upsert): the product behind the new offer, taken from the
     * card data without the validation of the public API (it never rejects what the legacy path accepted: duplicated
     * GTINs are legal here, a blank GTIN is null). An existing product is returned as is; an ARCHIVED one is
     * reactivated (the seller offers that SKU again). Emits nothing: the caller announces the product once the offer
     * row exists, so {@code published} is right.
     */
    @Transactional
    public Product adoptOrCreateForOffer(UUID companyId, UUID id, String sku, String name, String gtin,
                                         String unitText, String brand, String categoryId, String batchPolicy,
                                         BigDecimal weightKg, BigDecimal grossWeightKg, String dimensionsMm) {
        var existing = products.findById(id);
        if (existing.isPresent()) {
            Product p = existing.get();
            if (!p.getCompanyId().equals(companyId)) {
                throw notFound();
            }
            if (Product.ARCHIVED.equals(p.getStatus())) {
                p.setStatus(Product.ACTIVE);
                p.setUpdatedAt(clock.instant());
                products.saveAndFlush(p);
            }
            return p;
        }
        Product p = new Product();
        p.setId(id);
        p.setCompanyId(companyId);
        p.setSku(sku);
        p.setName(name);
        p.setGtin(gtin == null || gtin.isBlank() ? null : gtin.trim());
        p.setBrand(brand == null ? "" : brand.length() > 128 ? brand.substring(0, 128) : brand);
        p.setCategoryId(categoryId == null || categoryId.isBlank() ? null : categoryId);
        p.setBaseUnit(jdbc.queryForObject("SELECT product_unit_code(:unit)",
                new MapSqlParameterSource("unit", unitText), String.class));
        if (batchPolicy != null && BATCH_POLICIES.contains(batchPolicy)) {
            p.setBatchPolicy(batchPolicy);
        }
        p.setWeightKg(weightKg == null || weightKg.signum() < 0 ? BigDecimal.ZERO.setScale(3)
                : weightKg.setScale(3, RoundingMode.HALF_UP));
        p.setGrossWeightKg(grossWeightKg == null || grossWeightKg.signum() < 0 ? BigDecimal.ZERO.setScale(3)
                : grossWeightKg.setScale(3, RoundingMode.HALF_UP));
        p.setDimensionsMm(dimensionsMm == null ? "" : dimensionsMm.length() > 64 ? dimensionsMm.substring(0, 64)
                : dimensionsMm);
        p.setCreatedAt(clock.instant());
        p.setUpdatedAt(clock.instant());
        return products.saveAndFlush(p);
    }

    /** The company's product with this id, if any (another company's id is absent as well). */
    @Transactional(readOnly = true)
    public java.util.Optional<Product> find(UUID companyId, UUID id) {
        return products.findByIdAndCompanyId(id, companyId);
    }

    /** The company's products among these ids (unknown and foreign ids are simply absent). */
    @Transactional(readOnly = true)
    public List<Product> findAll(UUID companyId, java.util.Collection<UUID> ids) {
        return products.findAllById(ids).stream().filter(p -> p.getCompanyId().equals(companyId)).toList();
    }

    /** The company's product with this exact SKU, if any. */
    @Transactional(readOnly = true)
    public java.util.Optional<Product> findBySku(UUID companyId, String sku) {
        return products.findByCompanyIdAndSku(companyId, sku);
    }

    /** Display label of a unit code ({@code szt} -> {@code szt.}); the code itself when it is unknown. */
    @Transactional(readOnly = true)
    public String unitLabel(String code) {
        return jdbc.query("SELECT label FROM units WHERE code = :code", new MapSqlParameterSource("code", code),
                rs -> rs.next() ? rs.getString(1) : code);
    }

    /** Announces the product again after its offer was created or revived: {@code published} has changed. */
    @Transactional
    public void announce(UUID companyId, UUID id) {
        emit(require(companyId, id));
    }

    @Transactional(readOnly = true)
    public ProductView view(UUID id) {
        return views(List.of(require(Caller.companyId(), id))).getFirst();
    }

    /** Response shapes of several products with one query for offers and one for unit labels. */
    @Transactional(readOnly = true)
    public List<ProductView> views(List<Product> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<String, String> labels = new LinkedHashMap<>();
        jdbc.query("SELECT code, label FROM units", rs -> {
            labels.put(rs.getString("code"), rs.getString("label"));
        });
        Map<UUID, String> offerStatus = new LinkedHashMap<>();
        jdbc.query("SELECT id, status FROM offers WHERE id IN (:ids)",
                new MapSqlParameterSource("ids", list.stream().map(Product::getId).collect(Collectors.toSet())),
                rs -> {
                    offerStatus.put(rs.getObject("id", UUID.class), rs.getString("status"));
                });
        return list.stream().map(p -> {
            String offer = offerStatus.get(p.getId());
            return new ProductView(p.getId().toString(), p.getSku(), p.getName(), p.getGtin(), p.getGroupName(),
                    p.getBrand(), p.getCategoryId(), p.getBaseUnit(),
                    labels.getOrDefault(p.getBaseUnit(), p.getBaseUnit()), p.getVatRate(), p.getBatchPolicy(),
                    p.getMinShelfDays(), p.getWeightKg(), p.getGrossWeightKg(), p.getDimensionsMm(), p.getStatus(),
                    p.getUnitCost(), offer != null && !"ARCHIVED".equals(offer), offer, p.getSalePriceNet());
        }).toList();
    }

    /** Parses a path id: a malformed one cannot exist, so it is a 404 like any foreign id. */
    public static UUID id(String raw) {
        try {
            return Ids.uuid(raw);
        } catch (NotFoundException e) {
            throw notFound();
        }
    }

    // ------------------------------------------------------------------------------------------ internals

    private Product save(Product p) {
        p.setUpdatedAt(clock.instant());
        try {
            products.saveAndFlush(p);
        } catch (DataIntegrityViolationException e) {
            // a concurrent writer took the sku between our check and the insert
            if (e.getMessage() != null && e.getMessage().contains("uq_products_company_sku")) {
                throw new ConflictException("PRODUCT_SKU_EXISTS", "SKU already used: " + p.getSku());
            }
            throw e;
        }
        emit(p);
        return p;
    }

    private void apply(Product p, ProductInput in, boolean fresh) {
        String sku = text(in.sku(), 64, "sku", true);
        String name = text(in.name(), 255, "name", true);
        String gtin = text(in.gtin(), 14, "gtin", false);
        if (gtin.isEmpty()) {
            gtin = null;
        } else if (!(!fresh && gtin.equals(p.getGtin())) && !Gtin.isValid(gtin)) {
            // an unchanged GTIN of a stored product is not re-validated (seeded demo products carry bad check digits)
            throw new ValidationException("GTIN_INVALID", "GTIN check digit or length is invalid: " + gtin,
                    List.of(new FieldViolation("gtin", "GTIN_INVALID",
                            "GTIN must have 8, 12, 13 or 14 digits and a valid check digit")));
        }
        UUID company = p.getCompanyId();
        if (fresh ? products.existsByCompanyIdAndSku(company, sku)
                : products.existsByCompanyIdAndSkuAndIdNot(company, sku, p.getId())) {
            throw new ConflictException("PRODUCT_SKU_EXISTS", "SKU already used: " + sku);
        }
        if (gtin != null && !Product.ARCHIVED.equals(p.getStatus())
                && (fresh ? products.existsByCompanyIdAndGtinAndStatus(company, gtin, Product.ACTIVE)
                : products.existsByCompanyIdAndGtinAndStatusAndIdNot(company, gtin, Product.ACTIVE, p.getId()))) {
            throw new ConflictException("PRODUCT_GTIN_EXISTS", "GTIN already used by an active product: " + gtin);
        }
        String unit = unitOf(in);
        if (count("SELECT count(*) FROM units WHERE code = :v", unit) == 0) {
            throw new BadRequestException("Unknown baseUnit: " + unit);
        }
        if (!fresh && !unit.equals(p.getBaseUnit()) && hasStockHistory(p.getId())) {
            // quantities, batch costs and document lines are in the old unit: changing it would relabel them silently
            throw new ConflictException("PRODUCT_HAS_STOCK", "The base unit cannot change: the product has stock or "
                    + "posted documents in " + p.getBaseUnit());
        }
        if (!fresh && !unit.equals(p.getBaseUnit()) && Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM product_units WHERE product_id = :id AND unit_code = :v)",
                new MapSqlParameterSource("id", p.getId()).addValue("v", unit), Boolean.class))) {
            throw new ValidationException("UNIT_CONVERSION_INVALID",
                    "The base unit cannot be one of the product's additional units: " + unit);
        }
        String vat = in.vatRate() == null || in.vatRate().isBlank()
                ? "23" : in.vatRate().trim().toUpperCase(Locale.ROOT);
        if (!VAT_RATES.contains(vat)) {
            throw new BadRequestException("vatRate must be one of 23, 8, 5, 0, ZW");
        }
        String policy = in.batchPolicy() == null || in.batchPolicy().isBlank()
                ? "FEFO" : in.batchPolicy().trim().toUpperCase(Locale.ROOT);
        if (!BATCH_POLICIES.contains(policy)) {
            throw new BadRequestException("batchPolicy must be FEFO, FIFO or LIFO");
        }
        int shelf = in.minShelfDays() == null ? 7 : in.minShelfDays();
        if (shelf < 0) {
            throw new BadRequestException("minShelfDays must not be negative");
        }
        String category = text(in.categoryId(), 64, "categoryId", false);
        if (category.isEmpty()) {
            category = null;
        } else if (count("SELECT count(*) FROM categories WHERE id = :v", category) == 0) {
            throw new ValidationException("CATALOG_CATEGORY_UNKNOWN", "Unknown category: " + category);
        }
        p.setSku(sku);
        p.setName(name);
        p.setGtin(gtin);
        p.setGroupName(text(in.groupName(), 128, "groupName", false));
        p.setBrand(text(in.brand(), 128, "brand", false));
        p.setCategoryId(category);
        p.setBaseUnit(unit);
        p.setVatRate(vat);
        p.setBatchPolicy(policy);
        p.setMinShelfDays(shelf);
        p.setWeightKg(weight(in.weightKg(), "weightKg"));
        p.setGrossWeightKg(weight(in.grossWeightKg(), "grossWeightKg"));
        p.setDimensionsMm(text(in.dimensionsMm(), 64, "dimensionsMm", false));
        if (canSetSalePrice()) {
            boolean clear = Boolean.TRUE.equals(in.clearSalePrice());
            if (clear && in.salePriceNet() != null) {
                throw salePriceInvalid("salePriceNet and clearSalePrice cannot be sent together");
            }
            if (clear) {
                p.setSalePriceNet(null);
            } else if (in.salePriceNet() != null) {
                p.setSalePriceNet(salePrice(in.salePriceNet()));
            } // otherwise the stored price stays
        } // anybody else (a warehouse operator) neither sees nor sets it: the stored value stays
    }

    /** Roles of the product write rule that also work with prices; an operator creating a product is left out. */
    private static boolean canSetSalePrice() {
        return Caller.hasRole("COMPANY_ADMIN") || Caller.hasRole("WAREHOUSE_SUPERVISOR");
    }

    private static final BigDecimal MAX_SALE_PRICE = new BigDecimal("99999999999.9999");

    /** Range is checked before scaling: scaling a huge exponent would materialise it. */
    private static BigDecimal salePrice(BigDecimal raw) {
        if (raw.signum() < 0 || (long) raw.precision() - raw.scale() > 11) {
            throw salePriceInvalid("salePriceNet must be between 0 and 99999999999.9999");
        }
        if (raw.scale() > 12) { // rounding away a huge scale divides by a power of ten of that size
            throw salePriceInvalid("salePriceNet has too many decimal places");
        }
        BigDecimal price = raw.setScale(4, RoundingMode.HALF_UP);
        if (price.compareTo(MAX_SALE_PRICE) > 0) {
            throw salePriceInvalid("salePriceNet must be between 0 and 99999999999.9999");
        }
        return price;
    }

    private static ValidationException salePriceInvalid(String message) {
        return new ValidationException("PRICE_TIER_INVALID", message,
                List.of(new FieldViolation("salePriceNet", "PRICE_TIER_INVALID", message)));
    }

    private long count(String sql, String value) {
        Long n = jdbc.queryForObject(sql, new MapSqlParameterSource("v", value), Long.class);
        return n == null ? 0 : n;
    }

    /** Plain SQL, no entity: the offer's optimistic version belongs to the market side and is not bumped. */
    private void mirrorToOffer(Product p, boolean unitChanged) {
        // the offer keeps the unit text it was created with (buyers read it) until the base unit really changes
        jdbc.update("""
                UPDATE offers SET sku = :sku,
                                  unit = CASE WHEN :unitChanged THEN (SELECT label FROM units WHERE code = :unit)
                                              ELSE unit END,
                                  weight_kg = :weight, gross_weight_kg = :gross, dimensions_mm = :dims,
                                  batch_policy = :policy, min_shelf_days = :shelf
                WHERE id = :id
                """, new MapSqlParameterSource().addValue("id", p.getId()).addValue("sku", p.getSku())
                .addValue("unit", p.getBaseUnit()).addValue("unitChanged", unitChanged).addValue("weight", p.getWeightKg())
                .addValue("gross", p.getGrossWeightKg()).addValue("dims", p.getDimensionsMm())
                .addValue("policy", p.getBatchPolicy()).addValue("shelf", p.getMinShelfDays()));
    }

    private void emit(Product p) {
        String offer = jdbc.query("SELECT status FROM offers WHERE id = :id",
                new MapSqlParameterSource("id", p.getId()), rs -> rs.next() ? rs.getString(1) : null);
        emit(p, offer);
    }

    private void emit(Product p, String offer) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("productId", p.getId());
        payload.put("companyId", p.getCompanyId());
        payload.put("sku", p.getSku());
        payload.put("name", p.getName());
        payload.put("gtin", p.getGtin());
        payload.put("baseUnit", p.getBaseUnit());
        payload.put("vatRate", p.getVatRate());
        payload.put("groupName", p.getGroupName());
        payload.put("brand", p.getBrand());
        payload.put("status", p.getStatus());
        payload.put("published", offer != null && !"ARCHIVED".equals(offer));
        outbox.write("Product", p.getId(), props.topics().events(), PRODUCT_UPSERTED, 1, p.getCompanyId(), payload);
    }

    private static String text(String raw, int max, String field, boolean required) {
        String v = raw == null ? "" : raw.trim();
        if (required && v.isEmpty()) {
            throw new BadRequestException(field + " is required");
        }
        if (v.length() > max) {
            throw new BadRequestException(field + " is longer than " + max + " characters");
        }
        return v;
    }

    private static BigDecimal weight(BigDecimal raw, String field) {
        if (raw == null) {
            return BigDecimal.ZERO.setScale(3);
        }
        if (raw.signum() < 0) {
            throw new BadRequestException(field + " must not be negative");
        }
        return raw.setScale(3, RoundingMode.HALF_UP);
    }

    private static NotFoundException notFound() {
        return new NotFoundException("PRODUCT_NOT_FOUND", "Product not found");
    }
}
