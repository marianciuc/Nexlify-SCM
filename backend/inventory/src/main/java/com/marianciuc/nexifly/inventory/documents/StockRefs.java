package com.marianciuc.nexifly.inventory.documents;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.inventory.stock.Warehouse;
import com.marianciuc.nexifly.inventory.stock.WarehouseRepository;

/** Read-side reference data: the tenant's warehouses and the company products behind stock rows. */
@Component
public class StockRefs {

    /**
     * Display data of a company product. {@code baseUnitLabel} is the text printed on documents: the label of the
     * base unit, or the unit text of the product's offer when it has one (what marketplace flows always printed).
     */
    public record ProductInfo(UUID productId, String sku, String name, String gtin, String baseUnit,
                              String baseUnitLabel, BigDecimal weightKg) {
    }

    private static final String SELECT = """
            SELECT p.id, p.sku, p.name, p.gtin, p.base_unit, p.weight_kg,
                   COALESCE(NULLIF(o.unit, ''), u.label, p.base_unit) AS unit_label
            FROM products p
            LEFT JOIN offers o ON o.id = p.id
            LEFT JOIN units u ON u.code = p.base_unit
            """;

    private static final RowMapper<ProductInfo> MAPPER = StockRefs::map;

    private final WarehouseRepository warehouses;
    private final NamedParameterJdbcTemplate jdbc;

    public StockRefs(WarehouseRepository warehouses, NamedParameterJdbcTemplate jdbc) {
        this.warehouses = warehouses;
        this.jdbc = jdbc;
    }

    public Map<UUID, Warehouse> warehouses(UUID companyId) {
        return warehouses.findByOwnerCompanyIdOrderByCodeAsc(companyId).stream()
                .collect(Collectors.toMap(Warehouse::getId, Function.identity(), (a, b) -> a, LinkedHashMap::new));
    }

    public Optional<Warehouse> ownWarehouse(UUID companyId, String code) {
        if (code == null || code.isBlank()) {
            return Optional.empty();
        }
        return warehouses.findByOwnerCompanyIdAndCode(companyId, code.trim());
    }

    /** Products by id (any status, any company: callers pass ids of their own stock rows). */
    public Map<UUID, ProductInfo> products(Collection<UUID> productIds) {
        if (productIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, ProductInfo> out = new HashMap<>();
        jdbc.query(SELECT + " WHERE p.id IN (:ids)", new MapSqlParameterSource("ids", new LinkedHashSet<>(productIds)),
                MAPPER).forEach(p -> out.put(p.productId(), p));
        return out;
    }

    /** The company's ACTIVE products (PZ/PW line resolution), oldest first. */
    public List<ProductInfo> companyProducts(UUID companyId) {
        return jdbc.query(SELECT + " WHERE p.company_id = :company AND p.status = 'ACTIVE' ORDER BY p.created_at, p.id",
                new MapSqlParameterSource("company", companyId), MAPPER);
    }

    /** The company's ACTIVE products among these ids (PW/PZ lines that name their product). */
    public List<ProductInfo> activeProducts(UUID companyId, Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.query(SELECT + " WHERE p.company_id = :company AND p.status = 'ACTIVE' AND p.id IN (:ids)"
                        + " ORDER BY p.created_at, p.id",
                new MapSqlParameterSource("ids", new LinkedHashSet<>(ids)).addValue("company", companyId), MAPPER);
    }

    /** GTINs of the additional units of the company's products: gtin to product id to unit code. */
    public Map<String, Map<UUID, String>> unitGtins(UUID companyId) {
        Map<String, Map<UUID, String>> out = new HashMap<>();
        jdbc.query("""
                SELECT pu.gtin, pu.product_id, pu.unit_code FROM product_units pu
                JOIN products p ON p.id = pu.product_id
                WHERE p.company_id = :company AND pu.gtin IS NOT NULL""", new MapSqlParameterSource("company", companyId),
                rs -> {
                    out.computeIfAbsent(rs.getString("gtin"), g -> new HashMap<>())
                            .put(rs.getObject("product_id", UUID.class), rs.getString("unit_code"));
                });
        return out;
    }

    /** Name and archived flag of a counterparty of the company (read through SQL: documents never imports partner). */
    public record CounterpartyRef(String name, boolean archived) {
    }

    public Optional<CounterpartyRef> counterpartyRef(UUID companyId, UUID id) {
        return jdbc.query("SELECT name, status FROM counterparties WHERE id = :id AND company_id = :company",
                new MapSqlParameterSource("id", id).addValue("company", companyId),
                rs -> rs.next() ? Optional.of(new CounterpartyRef(rs.getString("name"),
                        "ARCHIVED".equals(rs.getString("status")))) : Optional.empty());
    }

    /** Name of the company's counterparty; empty for an unknown id and for another company's. */
    public Optional<String> counterpartyName(UUID companyId, UUID id) {
        return counterpartyRef(companyId, id).map(CounterpartyRef::name);
    }

    /** Printed label per unit code. */
    public Map<String, String> unitLabels() {
        Map<String, String> out = new HashMap<>();
        jdbc.query("SELECT code, label FROM units", rs -> {
            out.put(rs.getString("code"), rs.getString("label"));
        });
        return out;
    }

    /** Which of the ids are products of the company (any status). */
    public Set<UUID> ownProductIds(UUID companyId, Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Set.of();
        }
        return new LinkedHashSet<>(jdbc.queryForList("SELECT id FROM products WHERE company_id = :company AND id IN (:ids)",
                new MapSqlParameterSource("ids", new LinkedHashSet<>(ids)).addValue("company", companyId), UUID.class));
    }

    /** Master product ids behind published products (events keep carrying them); unpublished products have none. */
    public Map<UUID, UUID> masterProductIds(Collection<UUID> productIds) {
        if (productIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, UUID> out = new HashMap<>();
        jdbc.query("SELECT id, master_product_id FROM offers WHERE id IN (:ids)",
                new MapSqlParameterSource("ids", new LinkedHashSet<>(productIds)),
                rs -> {
                    out.put(rs.getObject("id", UUID.class), rs.getObject("master_product_id", UUID.class));
                });
        return out;
    }

    /**
     * Matches a document line to a product. The first step that has a hit decides: GTIN, then SKU (equal to the
     * short name or the product name, case-insensitive), then the exact normalised name. More than one hit at the
     * deciding step is {@code PRODUCT_AMBIGUOUS}; no hit at all is an empty result.
     */
    public static Optional<ProductInfo> match(List<ProductInfo> candidates, String gtin, String productName,
                                              String shortName) {
        return match(candidates, Map.of(), gtin, productName, shortName);
    }

    /**
     * As {@link #match(List, String, String, String)}; the GTIN of an additional unit of a product
     * ({@code unitGtins}: gtin to product id to unit code) matches that product too.
     */
    public static Optional<ProductInfo> match(List<ProductInfo> candidates, Map<String, Map<UUID, String>> unitGtins,
                                              String gtin, String productName, String shortName) {
        if (gtin != null && !gtin.isBlank()) {
            Map<UUID, String> ofUnits = unitGtins.getOrDefault(gtin.trim(), Map.of());
            Optional<ProductInfo> hit = decide(candidates,
                    p -> gtin.trim().equals(p.gtin()) || ofUnits.containsKey(p.productId()), "GTIN " + gtin.trim());
            if (hit.isPresent()) {
                return hit;
            }
        }
        Set<String> skus = new LinkedHashSet<>();
        Set<String> names = new LinkedHashSet<>();
        for (String raw : new String[]{productName, shortName}) {
            String key = norm(raw);
            if (!key.isEmpty()) {
                skus.add(key);
                names.add(key);
            }
        }
        if (skus.isEmpty()) {
            return Optional.empty();
        }
        Optional<ProductInfo> bySku = decide(candidates, p -> skus.contains(norm(p.sku())), "SKU " + skus);
        if (bySku.isPresent()) {
            return bySku;
        }
        return decide(candidates, p -> names.contains(norm(p.name())), "name " + names);
    }

    private static Optional<ProductInfo> decide(List<ProductInfo> candidates, Predicate<ProductInfo> test,
                                                String what) {
        List<ProductInfo> hits = new ArrayList<>();
        for (ProductInfo p : candidates) {
            if (test.test(p) && hits.stream().noneMatch(h -> h.productId().equals(p.productId()))) {
                hits.add(p);
            }
        }
        if (hits.size() > 1) {
            throw new ConflictException("PRODUCT_AMBIGUOUS", "More than one product matches " + what
                    + "; choose the product by id");
        }
        return hits.stream().findFirst();
    }

    static String norm(String value) {
        return value == null ? "" : value.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    private static ProductInfo map(ResultSet rs, int row) throws SQLException {
        BigDecimal weight = rs.getBigDecimal("weight_kg");
        return new ProductInfo(rs.getObject("id", UUID.class), rs.getString("sku"), rs.getString("name"),
                rs.getString("gtin"), rs.getString("base_unit"), rs.getString("unit_label"),
                weight == null ? BigDecimal.ZERO : weight);
    }
}
