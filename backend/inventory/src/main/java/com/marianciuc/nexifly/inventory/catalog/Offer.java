package com.marianciuc.nexifly.inventory.catalog;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.inventory.common.JsonText;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;
import tools.jackson.core.type.TypeReference;

/** A seller's offer for a master product (vault 33 §3 {@code offer}). */
@Entity
@Table(name = "offers")
@Getter
@Setter
public class Offer {

    /** Net unit price for quantities ≥ minQty. The first tier is the base price. */
    public record Tier(int minQty, BigDecimal unitPrice) {
    }

    private static final TypeReference<List<Tier>> TIERS = new TypeReference<>() {
    };
    private static final TypeReference<LinkedHashMap<String, String>> ATTRS = new TypeReference<>() {
    };

    @Id
    private UUID id;
    @Column(name = "master_product_id")
    private UUID masterProductId;
    @Column(name = "seller_company_id")
    private UUID sellerCompanyId;
    private String sku;
    @Enumerated(EnumType.STRING)
    private OfferStatus status;
    private String unit = "szt.";
    @Column(name = "net_price")
    private BigDecimal netPrice;
    @Column(name = "unit_cost")
    private BigDecimal unitCost = BigDecimal.ZERO;
    /** PRICE_LIST | MARKUP_RULE | MANUAL. */
    @Column(name = "price_source")
    private String priceSource = "MANUAL";
    /** manual | rule. */
    @Column(name = "price_mode")
    private String priceMode = "manual";
    @Column(name = "tiers")
    private String tiersJson = "[]";
    private int moq = 1;
    private int multiple = 1;
    /** FEFO | FIFO | LIFO. */
    @Column(name = "batch_policy")
    private String batchPolicy = "FEFO";
    @Column(name = "min_shelf_days")
    private int minShelfDays = 7;
    @Column(name = "lead_time_days")
    private int leadTimeDays = 2;
    @Column(name = "weight_kg")
    private BigDecimal weightKg = BigDecimal.ZERO;
    @Column(name = "units_per_carton")
    private int unitsPerCarton = 1;
    @Column(name = "cartons_per_pallet")
    private int cartonsPerPallet = 1;
    @Column(name = "gross_weight_kg")
    private BigDecimal grossWeightKg = BigDecimal.ZERO;
    @Column(name = "dimensions_mm")
    private String dimensionsMm = "";
    @Column(name = "attributes")
    private String attributesJson = "{}";
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "updated_at")
    private Instant updatedAt;
    @Version
    private long version;

    /** Tiers ascending by minQty; empty stored tiers → single base tier at {@link #netPrice}. */
    public List<Tier> tiers() {
        List<Tier> tiers = JsonText.read(tiersJson, TIERS, List.of());
        if (tiers.isEmpty() && netPrice != null) {
            return List.of(new Tier(1, netPrice));
        }
        return tiers.stream().sorted(java.util.Comparator.comparingInt(Tier::minQty)).toList();
    }

    public void tiers(List<Tier> tiers) {
        this.tiersJson = JsonText.write(tiers == null ? List.of() : tiers);
    }

    public Map<String, String> attributes() {
        return JsonText.read(attributesJson, ATTRS, new LinkedHashMap<>());
    }

    public void attributes(Map<String, String> attributes) {
        this.attributesJson = JsonText.write(attributes == null ? Map.of() : attributes);
    }

    /** Server-side unit price for a quantity: highest tier with minQty ≤ qty (base below the first threshold). */
    public BigDecimal unitPriceFor(int quantity) {
        List<Tier> tiers = tiers();
        Tier match = tiers.getFirst();
        for (Tier t : tiers) {
            if (quantity >= t.minQty()) {
                match = t;
            }
        }
        return match.unitPrice();
    }

    /** OFFER_QTY_RULE: at least MOQ and on the grid {@code moq + k × multiple}. */
    public boolean quantityAllowed(int quantity) {
        return quantity >= moq && (quantity - moq) % multiple == 0;
    }
}
