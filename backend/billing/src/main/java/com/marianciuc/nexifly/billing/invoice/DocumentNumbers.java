package com.marianciuc.nexifly.billing.invoice;

import java.time.Clock;
import java.time.YearMonth;
import java.util.UUID;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Gap-free numbering per (issuer, series, month) — I2, T-BIL-04. The upsert takes a row lock that is held until
 * the issuing transaction commits; a rollback also rolls the counter back, so numbers have no holes.
 */
@Component
@RequiredArgsConstructor
public class DocumentNumbers {

    private final JdbcTemplate jdbc;
    private final Clock clock;

    @Transactional(propagation = Propagation.MANDATORY)
    public String next(UUID issuerCompanyId, String series) {
        YearMonth period = YearMonth.now(clock.withZone(NexlifyTime.ZONE));
        Integer no = jdbc.queryForObject("""
                INSERT INTO invoice_sequences (issuer_company_id, series, period, last_no) VALUES (?, ?, ?, 1)
                ON CONFLICT (issuer_company_id, series, period)
                DO UPDATE SET last_no = invoice_sequences.last_no + 1
                RETURNING last_no
                """, Integer.class, issuerCompanyId, series, period.toString());
        return format(series, period, no == null ? 1 : no);
    }

    public static String format(String series, YearMonth period, int no) {
        String month = "%04d/%02d".formatted(period.getYear(), period.getMonthValue());
        return switch (series) {
            case "FV", "FK" -> "%s/%s/%05d".formatted(series, month, no);
            default -> "%s/%s/%04d".formatted(series, month, no);
        };
    }
}
