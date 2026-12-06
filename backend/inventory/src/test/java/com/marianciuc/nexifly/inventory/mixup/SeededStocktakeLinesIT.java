package com.marianciuc.nexifly.inventory.mixup;

import static org.assertj.core.api.Assertions.assertThat;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** The seeds run after V19 on a fresh database: their stocktake lines must carry the product and location. */
class SeededStocktakeLinesIT extends IntegrationTestBase {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void everySeededLineWithABatchHasProductAndLocation() {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stocktake_lines WHERE batch_id IS NOT NULL", Integer.class))
                .isPositive();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM stocktake_lines l JOIN batches b ON b.id = l.batch_id
                WHERE l.product_id IS DISTINCT FROM b.offer_id OR l.location_id IS DISTINCT FROM b.location_id""",
                Integer.class)).isZero();
    }
}
