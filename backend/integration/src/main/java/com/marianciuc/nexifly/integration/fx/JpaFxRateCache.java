package com.marianciuc.nexifly.integration.fx;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** {@link FxRateCache} on {@code fx_rates}. A cache failure only costs a call, it never fails a request. */
public class JpaFxRateCache implements FxRateCache {

    private static final Logger log = LoggerFactory.getLogger(JpaFxRateCache.class);

    private final FxRateRepository repo;
    private final Clock clock;

    public JpaFxRateCache(FxRateRepository repo, Clock clock) {
        this.repo = repo;
        this.clock = clock;
    }

    @Override
    public Optional<Entry> get(String mode, String currency, LocalDate date) {
        try {
            return repo.findById(new FxRateEn.Key(mode, currency, date))
                    .map(e -> new Entry(e.isPublished() ? new FxRate(currency, date, e.getMid(), e.getTableNo()) : null));
        } catch (RuntimeException e) {
            log.warn("FX cache read {} {} {} failed: {}", mode, currency, date, e.toString());
            return Optional.empty();
        }
    }

    @Override
    public void put(String mode, String currency, LocalDate date, FxRate rate) {
        try {
            FxRateEn e = new FxRateEn();
            e.setSource(mode);
            e.setCurrency(currency);
            e.setRateDate(date);
            e.setPublished(rate != null);
            e.setMid(rate == null ? null : rate.mid());
            e.setTableNo(rate == null ? null : rate.tableNo());
            e.setFetchedAt(clock.instant());
            repo.save(e);
        } catch (RuntimeException ex) {
            log.warn("FX cache write {} {} {} failed: {}", mode, currency, date, ex.toString());
        }
    }
}
