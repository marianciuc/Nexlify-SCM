package com.marianciuc.nexifly.integration.fx.web;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;

import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.integration.fx.FxRate;
import com.marianciuc.nexifly.integration.fx.FxRateService;
import com.marianciuc.nexifly.integration.fx.web.FxDtos.RateView;
import com.marianciuc.nexifly.integration.fx.web.FxDtos.VatConversionView;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** NBP exchange rates for the portal: the rate on a day and the PLN conversion of a foreign-currency VAT amount. */
@RestController
@RequestMapping("/api/v1/integration/fx-rates")
@PreAuthorize("isAuthenticated()")
public class FxRateController {

    private final FxRateService service;

    public FxRateController(FxRateService service) {
        this.service = service;
    }

    /** Last published rate on or before {@code date} (default today). */
    @GetMapping("/{currency}")
    public RateView rate(@PathVariable String currency, @RequestParam(required = false) String date) {
        LocalDate day = date(date, "date");
        FxRate r = service.asOf(currency, day);
        return new RateView(r.currency(), day == null ? LocalDate.now() : day, r.date(), r.mid(), r.tableNo(),
                service.mode());
    }

    /** PLN equivalent of {@code net}/{@code vat} in {@code currency} for a tax point (rate of the last business day before it). */
    @GetMapping("/{currency}/vat-conversion")
    public VatConversionView vatConversion(@PathVariable String currency, @RequestParam String taxPoint,
                                           @RequestParam String net, @RequestParam(required = false) String vat) {
        FxRateService.VatConversion c = service.convertForVat(currency, date(taxPoint, "taxPoint"),
                decimal(net, "net"), vat == null ? null : decimal(vat, "vat"));
        FxRate r = c.rate();
        return new VatConversionView(r.currency(), c.taxPoint(), r.date(), r.mid(), r.tableNo(), service.mode(),
                c.net(), c.vat(), c.gross(), c.netPln(), c.vatPln(), c.grossPln());
    }

    private static LocalDate date(String value, String name) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw new BadRequestException(name + " must be an ISO date (yyyy-MM-dd)");
        }
    }

    /** Plain non-negative decimal: up to 15 integer digits and 6 decimals; no exponent, sign or spaces (DoS guard). */
    private static final java.util.regex.Pattern AMOUNT = java.util.regex.Pattern.compile("\\d{1,15}(\\.\\d{1,6})?");

    private static BigDecimal decimal(String value, String name) {
        if (value == null || !AMOUNT.matcher(value).matches()) {
            throw new BadRequestException(name + " must be a non-negative decimal number (up to 15 integer digits and 6 decimals)");
        }
        return new BigDecimal(value);
    }
}
