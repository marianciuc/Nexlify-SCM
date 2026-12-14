package com.marianciuc.nexifly.billing.settlement.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.BillingFixtures;
import com.marianciuc.nexifly.billing.settlement.CounterpartySnapshotRepository;
import com.marianciuc.nexifly.billing.settlement.PaymentEntryRepository;
import com.marianciuc.nexifly.billing.settlement.PaymentViews;
import com.marianciuc.nexifly.billing.settlement.SettlementErrors;
import com.marianciuc.nexifly.billing.settlement.SettlementProperties;
import com.marianciuc.nexifly.billing.settlement.report.SettlementQueries.ItemRow;
import com.marianciuc.nexifly.billing.settlement.report.SettlementQueries.PaymentTotals;
import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The row cap of a payment demand: the filter is in the query and the cap refuses, never cuts. */
class DunningBasisTest {

    final UUID company = UUID.randomUUID();
    final UUID party = UUID.randomUUID();
    final SettlementQueries queries = mock(SettlementQueries.class);
    final SettlementReportService service = new SettlementReportService(queries, mock(StatutoryInterestRates.class),
            mock(SettlementProperties.class), mock(PaymentEntryRepository.class), mock(PaymentViews.class),
            mock(CounterpartySnapshotRepository.class),
            Clock.fixed(Instant.parse("2026-12-07T09:00:00Z"), NexlifyTime.ZONE));

    @BeforeEach
    void user() {
        BillingFixtures.login(BillingFixtures.user(company, "COMPANY_FINANCE"));
        when(queries.paymentTotals(any(), any())).thenReturn(List.of(new PaymentTotals(party, "Dłużnik", "5833012343",
                BigDecimal.ZERO, BigDecimal.ZERO, LocalDate.parse("2026-11-01"))));
    }

    @AfterEach
    void clear() {
        BillingFixtures.logout();
    }

    private List<ItemRow> rows(int n) {
        List<ItemRow> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            out.add(new ItemRow("RECEIVABLE", "SALES_INVOICE", UUID.randomUUID(), "FV/" + i, "DIRECT", "VAT", party,
                    "Dłużnik", LocalDate.parse("2026-11-01"), LocalDate.parse("2026-11-15"), new BigDecimal("10.00"),
                    BigDecimal.ZERO, new BigDecimal("10.00"), false, 22));
        }
        return out;
    }

    @Test
    void exactlyTheCapIsListedAndOneMoreIsRefused() {
        when(queries.overdueDirectItems(any(), any(), any(), anyInt())).thenReturn(rows(3));
        assertThat(service.dunningBasis(party, 3).items()).hasSize(3);
        verify(queries).overdueDirectItems(company, LocalDate.parse("2026-12-07"), party, 4); // one more than the cap

        when(queries.overdueDirectItems(any(), any(), any(), anyInt())).thenReturn(rows(4));
        assertThatThrownBy(() -> service.dunningBasis(party, 3)).isInstanceOf(ConflictException.class)
                .satisfies(e -> assertThat(((ConflictException) e).getCode())
                        .isEqualTo(SettlementErrors.SETTLEMENT_DEMAND_TOO_LARGE));
    }
}
