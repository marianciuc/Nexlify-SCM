package com.marianciuc.nexifly.inventory.product;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.product.ProductUnitRepository.UnitRow;
import com.marianciuc.nexifly.inventory.product.UnitDtos.ProductUnitInput;
import com.marianciuc.nexifly.inventory.product.UnitDtos.ProductUnitView;
import com.marianciuc.nexifly.inventory.product.UnitDtos.UnitView;

/**
 * Units of measure: the dictionary, the additional units of a product (carton = 12 base units) and the conversion of a
 * quantity entered in one of them into the base unit (stock is always kept in base units).
 */
@Service
public class UnitService {

    public static final String UNIT_CONVERSION_INVALID = "UNIT_CONVERSION_INVALID";

    /**
     * Result of {@link #toBase}: the quantity and unit price in base units; {@code enteredQuantity} and
     * {@code enteredUnit} (unit code) are set only when the line was entered in an additional unit.
     */
    public record Converted(int baseQuantity, BigDecimal basePrice, Integer enteredQuantity, String enteredUnit) {
    }

    private final ProductUnitRepository units;
    private final ProductService products;

    public UnitService(ProductUnitRepository units, ProductService products) {
        this.units = units;
        this.products = products;
    }

    // ------------------------------------------------------------------------------------------------ reads

    @Transactional(readOnly = true)
    public List<UnitView> dictionary() {
        return units.dictionary().stream().map(u -> new UnitView(u.getCode(), u.getLabel())).toList();
    }

    @Transactional(readOnly = true)
    public List<ProductUnitView> units(UUID productId) {
        products.require(Caller.companyId(), productId);
        Map<String, String> labels = labels(units.dictionary());
        return units.findByProductIdOrderByUnitCode(productId).stream()
                .map(u -> new ProductUnitView(u.getUnitCode(), labels.getOrDefault(u.getUnitCode(), u.getUnitCode()),
                        u.getFactor(), u.getGtin()))
                .toList();
    }

    // ------------------------------------------------------------------------------------------------ write

    /** Replaces the additional units of a product of the caller's company. */
    @Transactional
    public List<ProductUnitView> replace(UUID productId, List<ProductUnitInput> input) {
        Product p = products.require(Caller.companyId(), productId);
        Map<String, String> labels = labels(units.dictionary());
        Set<String> seen = new HashSet<>();
        List<ProductUnit> rows = new ArrayList<>();
        for (ProductUnitInput in : input == null ? List.<ProductUnitInput>of() : input) {
            String code = in == null || in.unitCode() == null ? "" : in.unitCode().trim();
            if (!labels.containsKey(code)) {
                throw invalid("Unknown unit: " + code, "unitCode");
            }
            if (code.equals(p.getBaseUnit())) {
                throw invalid("The base unit cannot be an additional unit: " + code, "unitCode");
            }
            if (!seen.add(code)) {
                throw invalid("Unit listed twice: " + code, "unitCode");
            }
            if (in.factor() == null || in.factor() < 2) {
                throw invalid("Factor must be at least 2", "factor");
            }
            String gtin = in.gtin() == null || in.gtin().isBlank() ? null : in.gtin().trim();
            if (gtin != null && !Gtin.isValid(gtin)) {
                throw new ValidationException("GTIN_INVALID", "GTIN check digit or length is invalid: " + gtin,
                        List.of(new FieldViolation("gtin", "GTIN_INVALID",
                                "GTIN must have 8, 12, 13 or 14 digits and a valid check digit")));
            }
            rows.add(new ProductUnit(productId, code, in.factor(), gtin));
        }
        units.deleteByProductId(productId);
        units.saveAll(rows);
        units.flush();
        return rows.stream()
                .sorted(java.util.Comparator.comparing(ProductUnit::getUnitCode))
                .map(u -> new ProductUnitView(u.getUnitCode(), labels.get(u.getUnitCode()), u.getFactor(), u.getGtin()))
                .toList();
    }

    // ------------------------------------------------------------------------------------------------ conversion

    /** Conversion for a product entity; the base label is the dictionary label of its base unit. */
    @Transactional(readOnly = true)
    public Converted toBase(Product p, String unitText, int quantity, BigDecimal price) {
        String baseLabel = isBlank(unitText) ? null : labels(units.dictionary()).get(p.getBaseUnit());
        return toBase(p.getId(), p.getBaseUnit(), baseLabel, unitText, quantity, price);
    }

    /**
     * Ruling 8: blank text, the base unit's code or label ({@code baseLabel} is the text printed for it, the offer's
     * unit text for a published product) → already base; a code or label of an additional unit → converted; any other
     * dictionary unit → {@code UNIT_CONVERSION_INVALID}; other free text → base.
     */
    @Transactional(readOnly = true)
    public Converted toBase(UUID productId, String baseUnit, String baseLabel, String unitText, int quantity,
                            BigDecimal price) {
        String key = key(unitText);
        Converted base = new Converted(quantity, price, null, null);
        if (key.isEmpty() || key.equals(key(baseUnit)) || key.equals(key(baseLabel))) {
            return base;
        }
        List<UnitRow> dictionary = units.dictionary();
        Map<String, String> labels = labels(dictionary);
        if (key.equals(key(labels.get(baseUnit)))) {
            return base;
        }
        for (ProductUnit u : units.findByProductIdOrderByUnitCode(productId)) {
            if (key.equals(key(u.getUnitCode())) || key.equals(key(labels.get(u.getUnitCode())))) {
                return convert(u, quantity, price);
            }
        }
        boolean known = dictionary.stream().anyMatch(d -> key.equals(key(d.getCode())) || key.equals(key(d.getLabel())));
        if (known) {
            throw new ValidationException(UNIT_CONVERSION_INVALID,
                    "Unit " + unitText.trim() + " is not configured for this product");
        }
        return base;
    }

    private static Converted convert(ProductUnit u, int quantity, BigDecimal price) {
        int baseQuantity;
        try {
            baseQuantity = Math.multiplyExact(quantity, u.getFactor());
        } catch (ArithmeticException e) {
            throw new ValidationException(UNIT_CONVERSION_INVALID,
                    "Quantity " + quantity + " " + u.getUnitCode() + " is above the supported stock quantity");
        }
        BigDecimal basePrice = price == null ? null
                : price.divide(BigDecimal.valueOf(u.getFactor()), 4, RoundingMode.HALF_UP);
        return new Converted(baseQuantity, basePrice, quantity, u.getUnitCode());
    }

    // ------------------------------------------------------------------------------------------------ internals

    private static Map<String, String> labels(List<UnitRow> dictionary) {
        Map<String, String> out = new LinkedHashMap<>();
        dictionary.forEach(u -> out.put(u.getCode(), u.getLabel()));
        return out;
    }

    /** Comparison key: trimmed, lower case, without trailing dots ("szt." = "szt"). */
    static String key(String text) {
        if (text == null) {
            return "";
        }
        String t = text.trim().toLowerCase(Locale.ROOT);
        int end = t.length();
        while (end > 0 && t.charAt(end - 1) == '.') {
            end--;
        }
        return t.substring(0, end).trim();
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static ValidationException invalid(String detail, String field) {
        return new ValidationException(UNIT_CONVERSION_INVALID, detail,
                List.of(new FieldViolation(field, UNIT_CONVERSION_INVALID, detail)));
    }
}
