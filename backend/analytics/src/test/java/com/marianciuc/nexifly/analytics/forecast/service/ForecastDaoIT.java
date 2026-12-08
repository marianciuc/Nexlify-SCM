package com.marianciuc.nexifly.analytics.forecast.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import com.marianciuc.nexifly.analytics.forecast.query.ForecastDao;
import com.marianciuc.nexifly.analytics.forecast.query.ForecastDao.LatestResult;
import com.marianciuc.nexifly.analytics.forecast.query.ResultRow;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.RunView;

/** Round trip of every result column (null and set), run rows and the empty inputs of the DAO. */
class ForecastDaoIT extends ForecastServiceItBase {

    @Autowired
    ForecastDao dao;
    @Autowired
    TransactionTemplate tx;

    UUID run(UUID company) {
        UUID id = UUID.randomUUID();
        dao.insertRun(id, company, "NIGHTLY", null, NOW, AS_OF_WEEK, "{}", null, "system");
        return id;
    }

    @Test
    void everyColumnRoundTrips() {
        UUID id = run(A);
        ResultRow full = new ResultRow(A, P1, "ORDER_NOW", "SMOOTH", "SES", 0.2, 30, 10.5, 9.25, 8.0,
                Instant.parse("2026-12-01T10:00:00Z"), 10.12, "[]", "[]", "[]", "[1.0]", 0.1834, -0.05, 0.9,
                0.25, 3.1234, 14.0, 1.5, "OBSERVED_PRODUCT", 4, SUPPLIER, "Agro", 20.0, 6.5, 27, 47, 5, 2, 40, 0.5,
                3, new BigDecimal("12.45"), 40, 100, 90, "BALANCED", "{\"d\": 10.0}");
        ResultRow empty = new ResultRow(A, P2, "NO_HISTORY", null, null, null, 0, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null);
        dao.insertResults(id, List.of(full, empty));
        dao.insertResults(id, List.of());
        dao.finishRun(id, NOW.plusSeconds(5), null, 2);

        List<LatestResult> latest = dao.latestResults(A);
        assertThat(latest).hasSize(2);
        assertThat(latest).allSatisfy(r -> {
            assertThat(r.runId()).isEqualTo(id);
            assertThat(r.finishedAt()).isEqualTo(NOW.plusSeconds(5));
        });
        ResultRow back = dao.latestResult(A, P1).orElseThrow().row();
        assertThat(back).usingRecursiveComparison().ignoringFields("excessValue").isEqualTo(full);
        assertThat(back.excessValue()).isEqualByComparingTo("12.45");
        assertThat(dao.latestResult(A, P2).orElseThrow().row()).isEqualTo(empty);
        assertThat(dao.run(A, id, NOW.minus(ForecastRunService.STALE_AFTER)).orElseThrow().products()).isEqualTo(2);
        assertThat(dao.run(B, id, NOW.minus(ForecastRunService.STALE_AFTER))).isEmpty();
    }

    @Test
    void runningRunHasNoFinishAndIsNotLatest() {
        UUID id = run(A);
        dao.insertResults(id, List.of(new ResultRow(A, P1, "OK", null, null, null, 9, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null)));

        RunView v = dao.run(A, id, NOW.minus(ForecastRunService.STALE_AFTER)).orElseThrow();
        assertThat(v.status()).isEqualTo("RUNNING");
        assertThat(v.finishedAt()).isNull();
        assertThat(v.error()).isNull();
        assertThat(dao.latestResults(A)).isEmpty();
        assertThat(dao.lastLimitedRunStart(A)).isEmpty();
    }

    @Test
    void emptyInputsAndLock() {
        assertThat(dao.weeklyDemand(A, Set.of(), AS_OF_WEEK, AS_OF_WEEK)).isEmpty();
        assertThat(dao.lastSale(A)).isEmpty();
        assertThat(dao.purchasedAndSold26(A, AS_OF_WEEK, AS_OF_WEEK)).isEmpty();
        assertThat(dao.receipts(A, LocalDate.of(2026, 1, 1))).isEmpty();
        assertThat(dao.productsWithZeroAvailableDay(A, LocalDate.of(2026, 1, 1))).isEmpty();
        tx.executeWithoutResult(s -> dao.lockCompany(A));
    }

    @Test
    void lastSaleAndReceiptsOfBothChannels() {
        sale(A, P1, Instant.parse("2026-11-03T10:00:00Z"), 1);
        marketOrder(A, Instant.parse("2026-11-20T10:00:00Z"), "COMPLETED", null, 2, P1.toString());
        UUID po = UUID.randomUUID();
        receipt(A, P1, SUPPLIER, "Agro", po, Instant.parse("2026-11-01T10:00:00Z"),
                Instant.parse("2026-11-10T10:00:00Z"), 5);

        assertThat(dao.lastSale(A)).containsEntry(P1, Instant.parse("2026-11-20T10:00:00Z"));
        assertThat(dao.receipts(A, LocalDate.of(2026, 1, 1))).singleElement().satisfies(r -> {
            assertThat(r.productId()).isEqualTo(P1);
            assertThat(r.quantity()).isEqualTo(5);
            assertThat(r.line().purchaseOrderId()).isEqualTo(po);
            assertThat(r.line().reversed()).isFalse();
            assertThat(r.line().sentAt()).isEqualTo(Instant.parse("2026-11-01T10:00:00Z"));
        });
        assertThat(dao.purchasedAndSold26(A, LocalDate.of(2026, 10, 5), AS_OF_WEEK).get(P1)).containsExactly(5, 3);
    }
}
