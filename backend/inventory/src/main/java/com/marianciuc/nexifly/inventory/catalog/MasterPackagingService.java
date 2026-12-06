package com.marianciuc.nexifly.inventory.catalog;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.marianciuc.nexifly.commons.error.ForbiddenException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Dec;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.config.InventoryProperties;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Logistics profile (packaging) of a MASTER product — vault note 33 §3 key decision: dimensions and weight of a
 * physical product do not depend on the seller. Source of truth = {@code product_packaging} (levels UNIT / CARTON /
 * PALLET); the packaging columns of {@code offers} are a mirror kept in sync here (V10). Every change publishes
 * {@code ProductLogisticsProfileChanged} per offer of the product (note 06 §4.3 payload, unchanged for logistic).
 *
 * <p>Who may change it (note 33 §7 {@code PUT /catalog/products/{id}/packaging}): CATALOG_MODERATOR always;
 * SALES_MANAGER / COMPANY_ADMIN only for a PROVISIONAL product created by their own company, or — "один раз заполнил
 * модератор или первый продавец" — while the product has no packaging yet and the company sells it.
 * Anyone else → 403 {@code PACKAGING_MASTER_LOCKED}.
 */
@Service
public class MasterPackagingService {

    /** Effective packaging (carton level + cartons per pallet), the shape of the SCR-203 "Opakowanie" tab. */
    public record Packaging(int unitsPerCarton, int cartonsPerPallet, BigDecimal grossWeightKg, String dimensionsMm) {

        public boolean sameAs(Packaging other) {
            return other != null && unitsPerCarton == other.unitsPerCarton && cartonsPerPallet == other.cartonsPerPallet
                    && grossWeightKg.compareTo(other.grossWeightKg) == 0
                    && Objects.equals(dimensionsMm, other.dimensionsMm);
        }
    }

    public record PackagingLevel(String level, int unitsPerLevel, String dimensionsMm, String grossWeightKg,
                                 boolean stackable) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record MasterPackagingView(String masterProductId, String status, boolean defined, boolean editable,
                                      int unitsPerCarton, int cartonsPerPallet, String grossWeightKg,
                                      String dimensionsMm, List<PackagingLevel> levels, String updatedAt) {
    }

    public record SavePackagingInput(Integer unitsPerCarton, Integer cartonsPerPallet, String grossWeightKg,
                                     String dimensionsMm, Boolean stackable) {
    }

    static final String MODERATOR = "CATALOG_MODERATOR";
    static final List<String> SELLER_ROLES = List.of("SALES_MANAGER", "COMPANY_ADMIN");
    private static final Pattern DIMENSIONS = Pattern.compile("(\\d+)\\D+(\\d+)\\D+(\\d+)");

    private final ProductPackagingRepository packaging;
    private final MasterProductRepository products;
    private final OfferRepository offers;
    private final OutboxWriter outbox;
    private final InventoryProperties props;
    private final Clock clock;
    private final NamedParameterJdbcTemplate jdbc;

    public MasterPackagingService(ProductPackagingRepository packaging, MasterProductRepository products,
                                  OfferRepository offers, OutboxWriter outbox, InventoryProperties props, Clock clock,
                                  NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.packaging = packaging;
        this.products = products;
        this.offers = offers;
        this.outbox = outbox;
        this.props = props;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- reads

    @Transactional(readOnly = true)
    public MasterPackagingView view(String rawMasterId) {
        MasterProduct master = master(rawMasterId);
        List<ProductPackaging> rows = packaging.findByMasterProductId(master.getId());
        Packaging p = effective(rows).orElse(new Packaging(1, 1, BigDecimal.ZERO, ""));
        Instant updated = rows.stream().map(ProductPackaging::getUpdatedAt).filter(Objects::nonNull)
                .max(Comparator.naturalOrder()).orElse(null);
        List<PackagingLevel> levels = rows.stream()
                .sorted(Comparator.comparingInt(r -> List.of(ProductPackaging.UNIT, ProductPackaging.CARTON,
                        ProductPackaging.PALLET).indexOf(r.getLevel())))
                .map(r -> new PackagingLevel(r.getLevel(), r.getUnitsPerLevel(), r.getDimensionsMm(),
                        weight(r.getGrossWeightKg()), r.isStackable()))
                .toList();
        return new MasterPackagingView(master.getId().toString(), master.getStatus().name(), !rows.isEmpty(),
                canEdit(master, !rows.isEmpty()), p.unitsPerCarton(), p.cartonsPerPallet(), weight(p.grossWeightKg()),
                p.dimensionsMm(), levels, updated == null ? null : updated.toString());
    }

    /** Packaging of the offer's master product; falls back to the offer mirror when the master has none yet. */
    @Transactional(readOnly = true)
    public Packaging forOffer(Offer offer) {
        return effective(packaging.findByMasterProductId(offer.getMasterProductId())).orElseGet(() -> mirror(offer));
    }

    /** Whether the caller may change the packaging of this offer's master product. */
    @Transactional(readOnly = true)
    public boolean editableFor(Offer offer) {
        return products.findById(offer.getMasterProductId())
                .map(m -> canEdit(m, !packaging.findByMasterProductId(m.getId()).isEmpty()))
                .orElse(false);
    }

    // ---------------------------------------------------------------- writes

    /** {@code PUT /api/v1/catalog/products/{id}/packaging}. */
    @Transactional
    public MasterPackagingView save(String rawMasterId, SavePackagingInput in) {
        MasterProduct master = master(rawMasterId);
        Packaging p = validate(in);
        apply(master, p, in.stackable() == null || in.stackable(), null);
        return view(master.getId().toString());
    }

    /**
     * Compatibility path of {@code PUT /seller/offers/{id}/packaging}: writes to the master product when the
     * packaging differs from it. Returns true when the master packaging changed (events already published).
     */
    @Transactional
    public boolean saveFromOffer(Offer offer, Packaging requested) {
        MasterProduct master = products.findById(offer.getMasterProductId())
                .orElseThrow(() -> new NotFoundException("Master product not found"));
        List<ProductPackaging> rows = packaging.findByMasterProductId(master.getId());
        Optional<Packaging> current = effective(rows);
        if (current.isPresent() && current.get().sameAs(requested)) {
            return false;
        }
        apply(master, requested, true, rows);
        return true;
    }

    /**
     * New offer of a seller (proposal / offer wizard): an existing master packaging is mirrored into the offer;
     * otherwise the packaging given with the offer becomes the master packaging ("first seller fills it").
     */
    @Transactional
    public void adoptFromOffer(MasterProduct master, Offer offer) {
        List<ProductPackaging> rows = packaging.findByMasterProductId(master.getId());
        Optional<Packaging> current = effective(rows);
        if (current.isPresent()) {
            writeMirror(offer, current.get());
            return;
        }
        Packaging own = mirror(offer);
        if (own.grossWeightKg().signum() > 0 || !own.dimensionsMm().isBlank() || own.unitsPerCarton() > 1
                || own.cartonsPerPallet() > 1) {
            upsertRows(master, own, true, rows);
        }
    }

    /** Validates a packaging payload; 422 {@code PACKAGING_INVALID}. */
    public static Packaging validate(SavePackagingInput in) {
        if (in == null || in.unitsPerCarton() == null || in.cartonsPerPallet() == null) {
            throw new ValidationException("PACKAGING_INVALID", "unitsPerCarton and cartonsPerPallet are required");
        }
        BigDecimal gross;
        try {
            gross = Dec.parseOrNull(in.grossWeightKg());
        } catch (NumberFormatException e) {
            gross = null;
        }
        if (in.unitsPerCarton() < 1 || in.cartonsPerPallet() < 1 || gross == null || gross.signum() < 0) {
            throw new ValidationException("PACKAGING_INVALID", "Packaging values must be positive");
        }
        String dims = in.dimensionsMm() == null ? "" : in.dimensionsMm().strip();
        if (dims.length() > 64) {
            throw new ValidationException("PACKAGING_INVALID", "dimensionsMm is longer than 64 characters");
        }
        return new Packaging(in.unitsPerCarton(), in.cartonsPerPallet(), gross.setScale(3, RoundingMode.HALF_UP), dims);
    }

    private void apply(MasterProduct master, Packaging p, boolean stackable, List<ProductPackaging> loaded) {
        List<ProductPackaging> rows = loaded != null ? loaded : packaging.findByMasterProductId(master.getId());
        if (!canEdit(master, !rows.isEmpty())) {
            throw new ForbiddenException("PACKAGING_MASTER_LOCKED",
                    "Packaging belongs to the master product and is maintained by the catalog moderation");
        }
        upsertRows(master, p, stackable, rows);
        for (Offer offer : offers.findByMasterProductId(master.getId())) {
            writeMirror(offer, p);
            if (offer.getStatus() != OfferStatus.ARCHIVED) {
                publishProfile(offer, p);
            }
        }
    }

    private void upsertRows(MasterProduct master, Packaging p, boolean stackable, List<ProductPackaging> rows) {
        Map<String, ProductPackaging> byLevel = rows.stream()
                .collect(Collectors.toMap(ProductPackaging::getLevel, Function.identity(), (a, b) -> a));
        Instant now = clock.instant();
        String actor = Caller.actor();
        BigDecimal unitWeight = master.getWeightKg() == null ? BigDecimal.ZERO : master.getWeightKg();
        level(byLevel, master, ProductPackaging.UNIT, 1, "", unitWeight, true, now, actor);
        level(byLevel, master, ProductPackaging.CARTON, p.unitsPerCarton(), p.dimensionsMm(), p.grossWeightKg(),
                stackable, now, actor);
        level(byLevel, master, ProductPackaging.PALLET, p.cartonsPerPallet(), "",
                p.grossWeightKg().multiply(BigDecimal.valueOf(p.cartonsPerPallet())), false, now, actor);
    }

    private void level(Map<String, ProductPackaging> byLevel, MasterProduct master, String level, int units,
                       String dims, BigDecimal gross, boolean stackable, Instant now, String actor) {
        ProductPackaging row = byLevel.get(level);
        if (row == null) {
            row = new ProductPackaging();
            row.setId(UUID.randomUUID());
            row.setMasterProductId(master.getId());
            row.setLevel(level);
        }
        row.setUnitsPerLevel(units);
        row.setDimensionsMm(dims);
        row.setGrossWeightKg(gross.setScale(3, RoundingMode.HALF_UP));
        row.setStackable(stackable);
        row.setUpdatedAt(now);
        row.setUpdatedBy(actor.length() > 128 ? actor.substring(0, 128) : actor);
        packaging.save(row);
    }

    /**
     * Writes the packaging into the offer and into the product of the same id (the product owns gross weight and
     * dimensions; plain SQL in the caller's transaction, so offer and product cannot diverge).
     */
    private void writeMirror(Offer offer, Packaging p) {
        offer.setUnitsPerCarton(p.unitsPerCarton());
        offer.setCartonsPerPallet(p.cartonsPerPallet());
        offer.setGrossWeightKg(p.grossWeightKg());
        offer.setDimensionsMm(p.dimensionsMm());
        jdbc.update("UPDATE products SET gross_weight_kg = :gross, dimensions_mm = :dims, updated_at = now() "
                        + "WHERE id = :id",
                new MapSqlParameterSource().addValue("gross", p.grossWeightKg()).addValue("dims", p.dimensionsMm())
                        .addValue("id", offer.getId()));
    }

    // ---------------------------------------------------------------- events

    /** Publishes {@code ProductLogisticsProfileChanged} for one offer with the master packaging. */
    public void publishProfile(Offer offer, Packaging p) {
        outbox.write("Offer", offer.getId(), props.topics().events(), "ProductLogisticsProfileChanged",
                logisticsProfile(offer, p));
    }

    /** Note 06 §4.3 payload: packaging levels CARTON (units per carton) and PALLET (cartons per pallet). */
    static Map<String, Object> logisticsProfile(Offer offer, Packaging p) {
        Integer length = null;
        Integer width = null;
        Integer height = null;
        Matcher m = DIMENSIONS.matcher(p.dimensionsMm());
        if (m.find()) {
            length = Integer.valueOf(m.group(1));
            width = Integer.valueOf(m.group(2));
            height = Integer.valueOf(m.group(3));
        }
        Map<String, Object> carton = new LinkedHashMap<>();
        carton.put("level", "CARTON");
        carton.put("unitsPerLevel", p.unitsPerCarton());
        carton.put("palletType", null);
        carton.put("lengthMm", length);
        carton.put("widthMm", width);
        carton.put("heightMm", height);
        carton.put("grossWeightKg", weight(p.grossWeightKg()));
        carton.put("stackable", true);
        carton.put("maxStackLayers", null);
        carton.put("thisSideUp", false);
        carton.put("fragile", false);
        Map<String, Object> pallet = new LinkedHashMap<>();
        pallet.put("level", "PALLET");
        pallet.put("unitsPerLevel", p.cartonsPerPallet());
        pallet.put("palletType", "EUR");
        pallet.put("lengthMm", 1200);
        pallet.put("widthMm", 800);
        pallet.put("heightMm", null);
        pallet.put("grossWeightKg", weight(p.grossWeightKg().multiply(BigDecimal.valueOf(p.cartonsPerPallet()))));
        pallet.put("stackable", false);
        pallet.put("maxStackLayers", null);
        pallet.put("thisSideUp", false);
        pallet.put("fragile", false);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("productId", offer.getId().toString());
        payload.put("offerId", offer.getId().toString());
        payload.put("masterProductId", offer.getMasterProductId().toString());
        payload.put("sellerCompanyId", offer.getSellerCompanyId().toString());
        payload.put("moq", offer.getMoq());
        payload.put("multiple", offer.getMultiple());
        payload.put("packaging", List.of(carton, pallet));
        return payload;
    }

    // ---------------------------------------------------------------- helpers

    static Optional<Packaging> effective(List<ProductPackaging> rows) {
        ProductPackaging carton = rows.stream().filter(r -> ProductPackaging.CARTON.equals(r.getLevel())).findFirst()
                .orElse(null);
        if (carton == null) {
            return Optional.empty();
        }
        int perPallet = rows.stream().filter(r -> ProductPackaging.PALLET.equals(r.getLevel())).findFirst()
                .map(ProductPackaging::getUnitsPerLevel).orElse(1);
        return Optional.of(new Packaging(carton.getUnitsPerLevel(), perPallet, carton.getGrossWeightKg(),
                carton.getDimensionsMm() == null ? "" : carton.getDimensionsMm()));
    }

    static Packaging mirror(Offer offer) {
        return new Packaging(Math.max(1, offer.getUnitsPerCarton()), Math.max(1, offer.getCartonsPerPallet()),
                offer.getGrossWeightKg() == null ? BigDecimal.ZERO : offer.getGrossWeightKg(),
                offer.getDimensionsMm() == null ? "" : offer.getDimensionsMm());
    }

    private boolean canEdit(MasterProduct master, boolean defined) {
        if (Caller.hasRole(MODERATOR)) {
            return true;
        }
        if (SELLER_ROLES.stream().noneMatch(Caller::hasRole)) {
            return false;
        }
        UUID company = Caller.companyId();
        if (master.getStatus() == MasterProductStatus.PROVISIONAL && company.equals(master.getCreatedByCompany())) {
            return true;
        }
        return !defined && offers.findByMasterProductId(master.getId()).stream()
                .anyMatch(o -> company.equals(o.getSellerCompanyId()));
    }

    private MasterProduct master(String rawId) {
        UUID id = Ids.uuidOrNull(rawId);
        return (id == null ? Optional.<MasterProduct>empty() : products.findById(id))
                .orElseThrow(() -> new NotFoundException("Master product not found"));
    }

    /** Weight as a decimal string with at least two decimals ("2.45", "0.375"). */
    public static String weight(BigDecimal kg) {
        if (kg == null) {
            return "0.00";
        }
        BigDecimal stripped = kg.stripTrailingZeros();
        return (stripped.scale() <= 2 ? kg.setScale(2, RoundingMode.HALF_UP) : stripped).toPlainString();
    }
}
