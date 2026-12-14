package com.marianciuc.nexifly.orders.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.marianciuc.nexifly.commons.http.InternalRestClients;
import com.marianciuc.nexifly.orders.config.OrdersProperties;
import com.marianciuc.nexifly.orders.domain.entity.DeliveryQuoteEn;
import com.marianciuc.nexifly.orders.repository.DeliveryQuoteRepository;
import com.marianciuc.nexifly.orders.web.Views;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * SCR-105 delivery windows: two delivery days (earliest date + next workday), 08–12 and 12–16 each. Regression for
 * E2E-01 on a Wednesday: lead times 2 and 3 days gave Friday/Saturday vs Monday/Tuesday windows, no common day.
 */
class DeliveryWindowsTest {

    private final DeliveryQuoteService service = new DeliveryQuoteService(mock(DeliveryQuoteRepository.class),
            mock(OrdersProperties.class), mock(InternalRestClients.class), Clock.systemUTC(), null);

    private List<String> days(LocalDate earliest) {
        DeliveryQuoteEn q = new DeliveryQuoteEn();
        q.setId(UUID.fromString("00000000-0000-0000-0000-00000000abcd"));
        q.setEarliestDate(earliest);
        return service.windows(q).stream().map(Views.DeliveryWindow::id).map(id -> id.split("\\|")[1] + "|" + id.split("\\|")[2])
                .toList();
    }

    @Test
    void midweekEarliestDateOffersItAndTheNextDay() {
        assertThat(days(LocalDate.of(2026, 12, 1))) // Tuesday
                .containsExactly("2026-12-01|8", "2026-12-01|12", "2026-12-02|8", "2026-12-02|12");
    }

    @Test
    void fridayIsFollowedByMondayNotByTheWeekend() {
        assertThat(days(LocalDate.of(2026, 12, 4))) // Friday
                .containsExactly("2026-12-04|8", "2026-12-04|12", "2026-12-07|8", "2026-12-07|12");
    }

    @Test
    void windowsSpanFourHoursFromTheStartHour() {
        DeliveryQuoteEn q = new DeliveryQuoteEn();
        q.setId(UUID.randomUUID());
        q.setEarliestDate(LocalDate.of(2026, 12, 4));
        Views.DeliveryWindow w = service.windows(q).get(1);
        assertThat(w.start()).isEqualTo("2026-12-04T11:00:00Z"); // 12:00 Europe/Warsaw (CET)
        assertThat(w.end()).isEqualTo("2026-12-04T15:00:00Z");
    }
}
