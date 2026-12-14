package com.marianciuc.nexifly.inventory.saga;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** TTL of soft reservations (note 16 T-INV "TTL"): the job drains due reservations in batches of 100. */
class ReservationExpiryJobTest {

    final ReservationService service = mock(ReservationService.class);
    final ReservationExpiryJob job = new ReservationExpiryJob(service);

    @Test
    @DisplayName("full batches are followed by another batch until a short one")
    void drainsUntilAShortBatch() {
        when(service.expireDue(100)).thenReturn(100, 100, 7);
        job.run();
        verify(service, times(3)).expireDue(100);
    }

    @Test
    void nothingDueRunsOneBatch() {
        when(service.expireDue(100)).thenReturn(0);
        job.run();
        verify(service, times(1)).expireDue(100);
    }

    @Test
    @DisplayName("unitCostNet keeps at least two decimals and drops trailing zeros beyond them")
    void costString() {
        assertThat(ReservationService.costString(new BigDecimal("6.0000"))).isEqualTo("6.00");
        assertThat(ReservationService.costString(new BigDecimal("8.7170"))).isEqualTo("8.717");
        assertThat(ReservationService.costString(new BigDecimal("1E+1"))).isEqualTo("10.00");
        assertThat(ReservationService.costString(null)).isEqualTo("0.00");
    }
}
