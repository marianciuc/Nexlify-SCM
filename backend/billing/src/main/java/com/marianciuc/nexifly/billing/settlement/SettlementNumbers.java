package com.marianciuc.nexifly.billing.settlement;

import java.util.UUID;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Gap-free numbers per (company, series, year) for KP, KW, RK and PB documents. The upsert row-locks the counter until
 * the surrounding transaction ends; a rollback rolls the counter back, so numbers have no holes. The year is the year
 * of the document date, chosen by the caller.
 */
@Component
@RequiredArgsConstructor
public class SettlementNumbers {

    public static final int KP_WIDTH = 4;
    public static final int KW_WIDTH = 4;
    public static final int RK_WIDTH = 3;
    public static final int PB_WIDTH = 5;
    /** Series of payments without a cash register (bank, card, other). */
    public static final String PB = "PB";

    /** {@code settlement_sequences.series VARCHAR(16)}. */
    public static final int SERIES_MAX = 16;
    public static final int YEAR_MIN = 2000;
    public static final int YEAR_MAX = 9999;

    private final JdbcTemplate jdbc;

    @Transactional(propagation = Propagation.MANDATORY)
    public String next(UUID companyId, String series, int year, int width) {
        if (series == null || series.isBlank() || series.length() > SERIES_MAX) {
            throw new IllegalArgumentException("series must be 1.." + SERIES_MAX + " characters: " + series);
        }
        if (year < YEAR_MIN || year > YEAR_MAX) {
            throw new IllegalArgumentException("year out of range " + YEAR_MIN + ".." + YEAR_MAX + ": " + year);
        }
        if (width < 1 || width > 9) {
            throw new IllegalArgumentException("width must be 1..9: " + width);
        }
        Integer no = jdbc.queryForObject("""
                INSERT INTO settlement_sequences (company_id, series, year, last_no) VALUES (?, ?, ?, 1)
                ON CONFLICT (company_id, series, year)
                DO UPDATE SET last_no = settlement_sequences.last_no + 1
                RETURNING last_no
                """, Integer.class, companyId, series, year);
        return format(series, year, no == null ? 1 : no, width);
    }

    /** {@code series/yyyy/no}, the number zero-padded to {@code width}. */
    public static String format(String series, int year, int no, int width) {
        return ("%s/%04d/%0" + width + "d").formatted(series, year, no);
    }

    public static String kp(String registerCode) {
        return "KP/" + registerCode;
    }

    public static String kw(String registerCode) {
        return "KW/" + registerCode;
    }

    public static String rk(String registerCode) {
        return "RK/" + registerCode;
    }
}
