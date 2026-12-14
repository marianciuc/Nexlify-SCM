package com.marianciuc.nexifly.integration.fx.web;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Wire types of {@code /api/v1/integration/fx-rates}; amounts are decimal strings, the mid has 4 dp. */
public final class FxDtos {

    private FxDtos() {
    }

    /**
     * @param requestedDate the day asked for; {@code rateDate} the publication day actually used (earlier on weekends
     *                      and holidays); {@code source} MOCK or LIVE
     */
    public record RateView(String currency, LocalDate requestedDate, LocalDate rateDate, BigDecimal mid, String table,
                           String source) {
    }

    /** Foreign-currency amounts and their PLN counterparts under the VAT rule (rate of the last business day before the tax point). */
    public record VatConversionView(String currency, LocalDate taxPoint, LocalDate rateDate, BigDecimal mid,
                                    String table, String source, BigDecimal net, BigDecimal vat, BigDecimal gross,
                                    BigDecimal netPln, BigDecimal vatPln, BigDecimal grossPln) {
    }
}
