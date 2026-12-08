package com.marianciuc.nexifly.analytics.forecast.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import com.marianciuc.nexifly.analytics.forecast.ForecastItBase;
import com.marianciuc.nexifly.analytics.forecast.inventory.InventorySnapshot;

class SnapshotStoreIT extends ForecastItBase {

    static final UUID A = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
    static final UUID B = UUID.fromString("00000000-0000-0000-0000-0000000000c2");
    static final UUID P1 = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    static final UUID P2 = UUID.fromString("00000000-0000-0000-0000-0000000000a2");
    static final LocalDate D1 = LocalDate.of(2026, 12, 8);

    @Autowired
    SnapshotStore realStore;
    @Autowired
    TransactionTemplate tx;

    /** save() is MANDATORY: the test plays the caller's write transaction. */
    final Saver store = new Saver();

    class Saver {
        void save(UUID c, InventorySnapshot s, LocalDate d) {
            tx.executeWithoutResult(t -> realStore.save(c, s, d));
        }
    }

    @BeforeEach
    void clean() {
        jdbc.execute("TRUNCATE product_dim, stock_snapshots");
    }

    InventorySnapshot snap(InventorySnapshot.ProductStock... p) {
        return new InventorySnapshot(Instant.parse("2026-12-08T10:00:00Z"), List.of(p));
    }

    List<Map<String, Object>> rows(UUID company) {
        return jdbc.queryForList(
                "SELECT * FROM stock_snapshots WHERE company_id = ? ORDER BY snapshot_date, product_id", company);
    }

    @Test
    void upsertsProductDim() {
        store.save(A, snap(stock(P1, "S-1", "Filtr", "Filtry", "ACTIVE", 10, 8, 2, "100.00")), D1);
        store.save(A, snap(stock(P1, "S-1B", "Filtr 2", null, "ARCHIVED", 10, 8, 2, "100.00")), D1);

        List<Map<String, Object>> dim = jdbc.queryForList("SELECT * FROM product_dim WHERE company_id = ?", A);
        assertThat(dim).hasSize(1);
        assertThat(dim.getFirst()).containsEntry("sku", "S-1B").containsEntry("name", "Filtr 2")
                .containsEntry("base_unit", "szt.").containsEntry("group_name", null)
                .containsEntry("status", "ARCHIVED");
        assertThat(dim.getFirst().get("updated_at")).isNotNull();
    }

    @Test
    void sameDayOverwritesNextDayAdds() {
        store.save(A, snap(stock(P1, "S-1", "F", "G", "ACTIVE", 10, 8, 2, "100.00")), D1);
        store.save(A, snap(stock(P1, "S-1", "F", "G", "ACTIVE", 7, 5, 3, "70.00")), D1);

        assertThat(rows(A)).hasSize(1);
        Map<String, Object> r = rows(A).getFirst();
        assertThat(r.get("on_hand")).isEqualTo(7);
        assertThat(r.get("available")).isEqualTo(5);
        assertThat(r.get("on_order")).isEqualTo(3);
        assertThat((BigDecimal) r.get("value_net")).isEqualByComparingTo("70.00");

        store.save(A, snap(stock(P1, "S-1", "F", "G", "ACTIVE", 9, 9, 0, "90.00")), D1.plusDays(1));

        assertThat(rows(A)).hasSize(2);
        assertThat(rows(A).get(1).get("on_hand")).isEqualTo(9);
    }

    @Test
    void otherCompanyRowsUntouched() {
        store.save(B, snap(stock(P1, "S-B", "B-name", "G", "ACTIVE", 1, 1, 0, "1.00")), D1);
        store.save(A, snap(stock(P1, "S-A", "A-name", "G", "ACTIVE", 50, 50, 0, "500.00"),
                stock(P2, "S-2", "Two", "G", "ACTIVE", 5, 5, 0, "5.00")), D1);

        assertThat(rows(B)).hasSize(1);
        assertThat(rows(B).getFirst().get("on_hand")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT name FROM product_dim WHERE company_id = ? AND product_id = ?",
                String.class, B, P1)).isEqualTo("B-name");
        assertThat(rows(A)).hasSize(2);
    }

    @Test
    void identitiesWrittenOnlyWhenChanged() {
        tx.executeWithoutResult(t -> realStore.saveIdentities(A, snap(
                stock(P1, "S-1", "F", "G", "ACTIVE", 1, 1, 0, "1.00"),
                stock(P2, "S-2", "F2", "G", "ACTIVE", 2, 2, 0, "2.00"))));
        jdbc.update("UPDATE product_dim SET updated_at = '2020-01-01T00:00:00Z'");

        tx.executeWithoutResult(t -> realStore.saveIdentities(A, snap(
                stock(P1, "S-1", "F", "G", "ACTIVE", 1, 1, 0, "1.00"),
                stock(P2, "S-2", "F2 renamed", "G", "ACTIVE", 2, 2, 0, "2.00"))));

        var dim = jdbc.queryForList("SELECT product_id, name, updated_at FROM product_dim ORDER BY product_id");
        assertThat(dim).hasSize(2);
        assertThat(dim.get(0).get("name")).isEqualTo("F");
        assertThat(((java.sql.Timestamp) dim.get(0).get("updated_at")).toInstant())
                .isEqualTo(Instant.parse("2020-01-01T00:00:00Z"));
        assertThat(dim.get(1).get("name")).isEqualTo("F2 renamed");
        assertThat(((java.sql.Timestamp) dim.get(1).get("updated_at")).toInstant())
                .isAfter(Instant.parse("2020-01-01T00:00:00Z"));
    }
}
