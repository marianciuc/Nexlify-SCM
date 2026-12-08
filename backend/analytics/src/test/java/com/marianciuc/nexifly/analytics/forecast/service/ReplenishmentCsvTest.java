package com.marianciuc.nexifly.analytics.forecast.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ReplenishmentItem;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ReplenishmentList;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.SupplierRef;

class ReplenishmentCsvTest {

    static ReplenishmentItem item(String id, String sku, String name, Double wape, String excessValue,
                                  SupplierRef supplier) {
        return new ReplenishmentItem(id, sku, name, "szt.", "ORDER_NOW", "SMOOTH", "SES", 12.5, 11.0, 12.34, wape,
                wape == null ? "TOO_FEW_WEEKS" : null, wape == null ? null : "GOOD", 14.0, "DEFAULT", 3.1, 40, 30,
                5, 0, 35, 0.4, null, excessValue, "BALANCED", 100, 90, supplier, null);
    }

    static ReplenishmentList list(List<ReplenishmentItem> items) {
        return new ReplenishmentList(null, null, Map.of(), items);
    }

    @Test
    void csvHasBomSemicolonAndPolishHeaders() {
        byte[] bytes = ReplenishmentCsv.write(list(List.of(item("p1", "SKU-1", "Śruba M8", 0.1834, "12.45",
                new SupplierRef("s1", "Hurt-Pol")))));

        assertThat(bytes).startsWith((byte) 0xEF, (byte) 0xBB, (byte) 0xBF);
        String text = new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
        String[] lines = text.split("\r\n");
        assertThat(lines).hasSize(2);
        String[] header = lines[0].split(";", -1);
        assertThat(header).hasSize(ReplenishmentCsv.HEADERS.size()).startsWith("ID produktu", "SKU", "Nazwa");
        assertThat(header).contains("Status", "Do zamówienia", "Punkt zamówienia", "Dostawca");
        String[] row = lines[1].split(";", -1);
        assertThat(row).hasSize(header.length);
        assertThat(row[0]).isEqualTo("p1");
        assertThat(row[2]).isEqualTo("Śruba M8");
        assertThat(row[9]).isEqualTo("12.34");        // forecastWeekly: dot decimals, no grouping
        assertThat(row[10]).isEqualTo("0.1834");      // wape as a fraction
        assertThat(row[11]).isEmpty();                // wapeReason null → empty
        assertThat(row[22]).isEqualTo("");            // excessQty null
        assertThat(row[23]).isEqualTo("12.45");       // money string as is
        assertThat(row[row.length - 2]).isEqualTo("Hurt-Pol");
        assertThat(row[row.length - 1]).isEmpty();    // warehouse null
    }

    @Test
    void textIsQuotedAndFormulasDefused() {
        byte[] bytes = ReplenishmentCsv.write(list(List.of(
                item("p1", "=SUM(A1)", "A;B \"C\"", null, null, new SupplierRef("s1", "+cmd|x")),
                item("p2", "-5", "line\nbreak", 2.0, null, null))));
        String text = new String(bytes, StandardCharsets.UTF_8);

        assertThat(text).contains("'=SUM(A1)");
        assertThat(text).contains("\"A;B \"\"C\"\"\"");
        assertThat(text).contains("'+cmd|x");
        assertThat(text).contains("\"line\nbreak\"");
        assertThat(text).contains(";TOO_FEW_WEEKS;");
        // a wape of 2.0 prints as "2", not "2.0"
        assertThat(text).contains(";2;");
    }

    @Test
    void truncatesAtTenThousandRows() {
        List<ReplenishmentItem> items = new ArrayList<>();
        for (int i = 0; i < ReplenishmentCsv.MAX_ROWS + 5; i++) {
            items.add(item("p" + i, "S" + i, "N" + i, 0.1, null, null));
        }
        byte[] bytes = ReplenishmentCsv.write(list(items));
        long lines = new String(bytes, StandardCharsets.UTF_8).lines().count();
        assertThat(lines).isEqualTo(ReplenishmentCsv.MAX_ROWS + 1);
        assertThat(ReplenishmentCsv.truncated(list(items))).isTrue();
        assertThat(ReplenishmentCsv.truncated(list(items.subList(0, 3)))).isFalse();
    }

    @Test
    void emptyListIsHeaderOnly() {
        byte[] bytes = ReplenishmentCsv.write(list(List.of()));
        assertThat(new String(bytes, StandardCharsets.UTF_8).lines().count()).isEqualTo(1);
    }
}
