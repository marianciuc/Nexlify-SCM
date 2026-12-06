package com.marianciuc.nexifly.inventory.product;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-only product data for stock paths that print or weigh what lies in a warehouse (picking, packing, transfers).
 * Plain SQL, so the package stays free of {@code catalog}.
 */
@Component
public class ProductReads {

    private final NamedParameterJdbcTemplate jdbc;

    public ProductReads(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Product name per id. */
    @Transactional(readOnly = true)
    public Map<UUID, String> names(Collection<UUID> ids) {
        Map<UUID, String> out = new HashMap<>();
        query("SELECT id, name AS v FROM products WHERE id IN (:ids)", ids, (id, rs) -> out.put(id, rs));
        return out;
    }

    /** SKU per product id; unknown ids are absent. */
    @Transactional(readOnly = true)
    public Map<UUID, String> skus(Collection<UUID> ids) {
        Map<UUID, String> out = new HashMap<>();
        query("SELECT id, sku AS v FROM products WHERE id IN (:ids)", ids, out::put);
        return out;
    }

    /** Weight of one base unit per product id; unknown ids are absent. */
    @Transactional(readOnly = true)
    public Map<UUID, BigDecimal> unitWeights(Collection<UUID> ids) {
        Map<UUID, BigDecimal> out = new HashMap<>();
        query("SELECT id, weight_kg::text AS v FROM products WHERE id IN (:ids)", ids,
                (id, v) -> out.put(id, new BigDecimal(v)));
        return out;
    }

    /**
     * Unit text printed for a product: the unit text of its offer when it has one (what marketplace flows always
     * printed), otherwise the label of its base unit.
     */
    @Transactional(readOnly = true)
    public Map<UUID, String> unitLabels(Collection<UUID> ids) {
        Map<UUID, String> out = new HashMap<>();
        query("""
                SELECT p.id, COALESCE(NULLIF(o.unit, ''), u.label, p.base_unit) AS v
                FROM products p LEFT JOIN offers o ON o.id = p.id LEFT JOIN units u ON u.code = p.base_unit
                WHERE p.id IN (:ids)""", ids, out::put);
        return out;
    }

    private void query(String sql, Collection<UUID> ids, java.util.function.BiConsumer<UUID, String> sink) {
        if (ids.isEmpty()) {
            return;
        }
        jdbc.query(sql, new MapSqlParameterSource("ids", new LinkedHashSet<>(ids)), rs -> {
            sink.accept(rs.getObject("id", UUID.class), rs.getString("v"));
        });
    }
}
