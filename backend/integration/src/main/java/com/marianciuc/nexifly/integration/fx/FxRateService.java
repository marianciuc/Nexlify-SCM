package com.marianciuc.nexifly.integration.fx;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import org.springframework.http.HttpStatus;

/**
 * NBP rates for the domain. {@link #asOf} = last published rate on or before a day (walks back over weekends and
 * holidays, bounded by {@code maxLookbackDays}); {@link #forVatTaxPoint} / {@link #convertForVat} = the Polish VAT rule
 * for an invoice in a foreign currency (art. 31a ustawy o VAT): the average rate of the last business day that
 * <em>precedes</em> the tax point, and the VAT amount converted separately, each rounded to grosze.
 */
public class FxRateService {

    /** Currencies of NBP table A. */
    static final Set<String> TABLE_A = Set.of("THB", "USD", "AUD", "HKD", "CAD", "NZD", "SGD", "EUR", "HUF", "CHF",
            "GBP", "UAH", "JPY", "CZK", "DKK", "ISK", "NOK", "SEK", "RON", "TRY", "ILS", "CLP", "PHP", "MXN", "ZAR",
            "BRL", "MYR", "IDR", "INR", "KRW", "CNY", "XDR");
    static final LocalDate ARCHIVE_START = LocalDate.of(2002, 1, 2);
    private static final ZoneId WARSAW = ZoneId.of("Europe/Warsaw");

    private final FxRateSource source;
    private final FxRateCache cache;
    private final Clock clock;
    private final int maxLookbackDays;

    public FxRateService(FxRateSource source, FxRateCache cache, Clock clock, int maxLookbackDays) {
        this.source = source;
        this.cache = cache;
        this.clock = clock;
        this.maxLookbackDays = maxLookbackDays;
    }

    public String mode() {
        return source.mode();
    }

    /** A VAT amount in a foreign currency expressed in PLN. */
    public record VatConversion(FxRate rate, LocalDate taxPoint, BigDecimal net, BigDecimal vat, BigDecimal gross,
                                BigDecimal netPln, BigDecimal vatPln, BigDecimal grossPln) {
    }

    /** Last rate published on or before {@code date} (default: today); PLN is 1 on any day. */
    public FxRate asOf(String currency, LocalDate date) {
        String code = normalize(currency);
        LocalDate day = date == null ? today() : date;
        checkDate(day);
        if ("PLN".equals(code)) {
            return new FxRate("PLN", day, BigDecimal.ONE.setScale(4), "-");
        }
        for (int back = 0; back <= maxLookbackDays; back++) {
            LocalDate d = day.minusDays(back);
            if (d.isBefore(ARCHIVE_START)) {
                break;
            }
            Optional<FxRate> rate = rateOn(code, d);
            if (rate.isPresent()) {
                return rate.get();
            }
        }
        throw new NotFoundException("FX_RATE_NOT_FOUND",
                "No NBP table A rate for " + code + " within " + maxLookbackDays + " days up to " + day);
    }

    /** VAT rule: the rate of the last business day before the tax point (the tax point day itself never counts). */
    public FxRate forVatTaxPoint(String currency, LocalDate taxPoint) {
        if (taxPoint == null) {
            throw new ValidationException("FX_DATE_INVALID", "taxPoint is required");
        }
        checkDate(taxPoint);
        return asOf(currency, taxPoint.minusDays(1));
    }

    public VatConversion convertForVat(String currency, LocalDate taxPoint, BigDecimal net, BigDecimal vat) {
        FxRate rate = forVatTaxPoint(currency, taxPoint);
        BigDecimal n = net.setScale(2, RoundingMode.HALF_UP);
        BigDecimal v = (vat == null ? BigDecimal.ZERO : vat).setScale(2, RoundingMode.HALF_UP);
        BigDecimal netPln = n.multiply(rate.mid()).setScale(2, RoundingMode.HALF_UP);
        BigDecimal vatPln = v.multiply(rate.mid()).setScale(2, RoundingMode.HALF_UP);
        return new VatConversion(rate, taxPoint, n, v, n.add(v), netPln, vatPln, netPln.add(vatPln));
    }

    /** The rate NBP published exactly on {@code date}, from the cache or the source. */
    Optional<FxRate> rateOn(String code, LocalDate date) {
        String mode = source.mode();
        Optional<FxRateCache.Entry> hit = cache.get(mode, code, date);
        if (hit.isPresent()) {
            return Optional.ofNullable(hit.get().rate());
        }
        Optional<FxRate> fetched;
        try {
            fetched = source.fetch(code, date);
        } catch (FxUnavailableException e) {
            throw new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE,
                    "Exchange rates are temporarily unavailable, please try again");
        }
        if (fetched.isPresent()) {
            cache.put(mode, code, date, fetched.get());
        } else if (date.isBefore(today())) {
            cache.put(mode, code, date, null);              // that day is over: no table will appear any more
        }
        return fetched;
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(WARSAW));
    }

    private void checkDate(LocalDate date) {
        if (date.isAfter(today())) {
            throw new ValidationException("FX_DATE_INVALID", "The date " + date + " is in the future");
        }
        if (date.isBefore(ARCHIVE_START)) {
            throw new ValidationException("FX_DATE_INVALID", "NBP rates start at " + ARCHIVE_START);
        }
    }

    static String normalize(String currency) {
        String code = currency == null ? "" : currency.trim().toUpperCase(Locale.ROOT);
        if (!"PLN".equals(code) && !TABLE_A.contains(code)) {
            throw new ValidationException("FX_CURRENCY_UNSUPPORTED", "Currency " + code + " is not in NBP table A");
        }
        return code;
    }
}
