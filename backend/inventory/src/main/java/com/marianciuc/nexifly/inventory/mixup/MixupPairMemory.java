package com.marianciuc.nexifly.inventory.mixup;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Pairs the user already settled by hand (an RW with a PW of the same size, a corrected receipt). They are never
 * hinted; they only raise the score of the pair in later rules. Product ids are stored in ascending order.
 */
@Component
public class MixupPairMemory {

    public static final String MANUAL_COMPENSATION = "MANUAL_COMPENSATION";
    public static final String RECEIPT_CORRECTION = "RECEIPT_CORRECTION";

    private final JdbcTemplate jdbc;

    public MixupPairMemory(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Key of an unordered pair in one warehouse. */
    public static String key(UUID warehouseId, UUID a, UUID b) {
        String x = a.toString();
        String y = b.toString();
        return x.compareTo(y) <= 0 ? warehouseId + "|" + x + "|" + y : warehouseId + "|" + y + "|" + x;
    }

    /** Keys of every remembered pair of the company (the table only grows with pairs a person settled by hand). */
    public Set<String> keys(UUID companyId) {
        Set<String> keys = new HashSet<>();
        jdbc.query("SELECT warehouse_id, product_a, product_b FROM mixup_pair_memory WHERE company_id = ?",
                rs -> {
                    keys.add(key(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class)));
                }, companyId);
        return keys;
    }

    /** True when the pair was new. */
    public boolean remember(UUID companyId, UUID warehouseId, UUID a, UUID b, String kind) {
        boolean ordered = a.toString().compareTo(b.toString()) <= 0;
        return jdbc.update("""
                INSERT INTO mixup_pair_memory (company_id, warehouse_id, product_a, product_b, kind)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING""", companyId, warehouseId, ordered ? a : b,
                ordered ? b : a, kind) > 0;
    }
}
