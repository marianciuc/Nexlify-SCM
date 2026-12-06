package com.marianciuc.nexifly.inventory.trade.price;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.inventory.product.Product;
import com.marianciuc.nexifly.inventory.product.ProductService;

/** Checks shared by price lists and individual prices: periods, tiers and the products they name. */
public final class PriceRules {

    public static final int MAX_ROWS = 2000;
    /** numeric(15,4) holds 11 integer digits. */
    static final BigDecimal MAX_PRICE = new BigDecimal("99999999999.9999");

    private PriceRules() {
    }

    public static void period(LocalDate from, LocalDate to) {
        if (from != null && to != null && to.isBefore(from)) {
            throw new ValidationException("PRICE_PERIOD_INVALID", "validTo is before validFrom",
                    List.of(new FieldViolation("validTo", "PRICE_PERIOD_INVALID", "validTo must not be before validFrom")));
        }
    }

    static int minQty(Integer raw) {
        int qty = raw == null ? 1 : raw;
        if (qty < 0) {
            throw tier("minQty", "minQty must not be negative");
        }
        return qty;
    }

    /** The price rounded to 4 decimals; missing is 400, negative or too large is 422. */
    public static BigDecimal netPrice(BigDecimal raw) {
        if (raw == null) {
            throw new BadRequestException("netPrice is required");
        }
        if (raw.signum() < 0) {
            throw tier("netPrice", "netPrice must not be negative");
        }
        // magnitude first: scaling a number like 1e999999999 would materialise a gigantic value
        if ((long) raw.precision() - raw.scale() > 11) { // long: the scale may be near Integer.MIN_VALUE
            throw tier("netPrice", "netPrice is too large");
        }
        // and the other end: rounding away a scale like 2000000000 divides by a power of ten of that size
        if (raw.scale() > 12) {
            throw tier("netPrice", "netPrice has too many decimal places");
        }
        BigDecimal price = raw.setScale(4, RoundingMode.HALF_UP);
        if (price.compareTo(MAX_PRICE) > 0) {
            throw tier("netPrice", "netPrice is too large");
        }
        return price;
    }

    public static ValidationException tier(String field, String message) {
        return new ValidationException("PRICE_TIER_INVALID", message,
                List.of(new FieldViolation(field, "PRICE_TIER_INVALID", message)));
    }

    public static void sizeOk(int rows) {
        if (rows > MAX_ROWS) {
            throw new BadRequestException("At most " + MAX_ROWS + " rows per request");
        }
    }

    public static UUID productId(UUID raw) {
        if (raw == null) {
            throw new BadRequestException("productId is required");
        }
        return raw;
    }

    /** The company's products behind these ids; a foreign or unknown one is 404 PRODUCT_NOT_FOUND. */
    public static Map<UUID, Product> products(ProductService products, UUID company, Iterable<UUID> ids) {
        Set<UUID> distinct = new LinkedHashSet<>();
        ids.forEach(distinct::add);
        Map<UUID, Product> found = products.findAll(company, distinct).stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));
        for (UUID id : distinct) {
            if (!found.containsKey(id)) {
                throw new NotFoundException("PRODUCT_NOT_FOUND", "Product not found");
            }
        }
        return found;
    }
}
