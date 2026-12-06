package com.marianciuc.nexifly.integration.opening;

import com.marianciuc.nexifly.integration.export.SpreadsheetWriter;
import java.util.List;

/** Empty import file with the twelve columns and one example row (dates as text: yyyy-MM-dd or dd.MM.yyyy). */
public final class OpeningStockTemplate {

    public static final List<String> COLUMNS = List.of("sku", "name", "gtin", "unit", "vat", "group", "warehouse",
            "location", "quantity", "unit_cost", "batch_no", "expiry");
    static final List<String> EXAMPLE = List.of("SKU-001", "Przykładowy produkt 1 l", "5901234123457", "szt", "23",
            "Napoje", "MAG-1", "A-01-01", "120", "12,50", "P-2026-12", "2027-12-31");

    private OpeningStockTemplate() {
    }

    public static byte[] csv() {
        return SpreadsheetWriter.csv(COLUMNS, List.of(EXAMPLE));
    }

    public static byte[] xlsx() {
        return SpreadsheetWriter.xlsx(COLUMNS, List.of(EXAMPLE));
    }
}
