package com.marianciuc.nexifly.integration.fx;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** {@code fx_rates}: NBP table A rate (or "no publication") per source, currency and day. */
@Entity
@Table(name = "fx_rates")
@IdClass(FxRateEn.Key.class)
@Getter
@Setter
public class FxRateEn {

    @Id
    private String source;
    @Id
    private String currency;
    @Id
    @Column(name = "rate_date")
    private LocalDate rateDate;
    private boolean published;
    private BigDecimal mid;
    @Column(name = "table_no")
    private String tableNo;
    @Column(name = "fetched_at")
    private Instant fetchedAt;

    @lombok.Data
    @lombok.NoArgsConstructor
    @lombok.AllArgsConstructor
    public static class Key implements Serializable {
        private String source;
        private String currency;
        private LocalDate rateDate;
    }
}
