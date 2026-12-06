package com.marianciuc.nexifly.inventory.imports;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

/** Wire shapes of {@code POST /api/v1/inventory/opening-stock}. */
public final class OpeningStockDtos {

    /** More rows than this is a 400 {@code VALIDATION_FAILED}; integration rejects such a file earlier. */
    public static final int MAX_ROWS = 5000;

    private OpeningStockDtos() {
    }

    public record Request(@NotEmpty @Size(max = MAX_ROWS) List<@Valid Row> rows) {
    }

    /** One file row; every value is the text of the cell. {@code rowNo} is the line of the file (header = 1). */
    public record Row(Integer rowNo, String sku, String name, String gtin, String unit, String vat, String group,
                      String warehouse, String location, String quantity, String unitCost, String batchNo,
                      String expiry) {
    }

    /** {@code rowNo} 0 = the issue concerns the whole file (plan limit); {@code column} may be empty then. */
    public record Issue(int rowNo, String column, String code, String message) {
    }

    /**
     * Result of a dry run or an apply. {@code documentNumbers} is empty on a dry run; {@code truncated} is true when
     * more issues were found than the report keeps.
     */
    public record Report(boolean valid, int productsToCreate, int productsExisting, int stockLines,
                         List<String> documentNumbers, List<Issue> issues, boolean truncated) {
    }
}
