package com.marianciuc.nexifly.billing.settlement.report;

import java.util.List;

import com.marianciuc.nexifly.billing.settlement.report.InterestEstimator.Rate;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** The verified statutory rates ({@code statutory_interest_rates}, V9), one small read per request. */
@Component
@RequiredArgsConstructor
public class StatutoryInterestRates {

    private final JdbcTemplate jdbc;

    public List<Rate> all() {
        return jdbc.query("SELECT valid_from, rate_pct FROM statutory_interest_rates ORDER BY valid_from",
                (rs, i) -> new Rate(rs.getDate("valid_from").toLocalDate(), rs.getBigDecimal("rate_pct")));
    }
}
