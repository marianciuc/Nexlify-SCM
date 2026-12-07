package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;

import com.marianciuc.nexifly.billing.settlement.CounterpartyRefs;
import com.marianciuc.nexifly.billing.settlement.CounterpartySnapshot;
import com.marianciuc.nexifly.billing.settlement.InventoryRefsClient.CounterpartyData;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;

/** Counterparty snapshots refreshed from inventory (mocked client) on the real schema. */
@Tag("integration")
class CounterpartyRefsIT extends SettlementItBase {

    @Autowired CounterpartyRefs counterparties;

    private int rows(UUID id) {
        return jdbc.queryForObject("SELECT count(*) FROM counterparty_snapshots WHERE company_id = ? AND counterparty_id = ?",
                Integer.class, seller, id);
    }

    private static DomainException down() {
        return new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE,
                "inventory is unavailable");
    }

    @Test
    void resolveStoresSnapshot() {
        today(LocalDate.of(2026, 6, 15));
        UUID id = counterparty("Hurt Sp. z o.o.", "5260250995", true, false);

        CounterpartySnapshot s = counterparties.resolve(seller, id).orElseThrow();

        assertThat(s.getCompanyId()).isEqualTo(seller);
        assertThat(s.getCounterpartyId()).isEqualTo(id);
        assertThat(s.getName()).isEqualTo("Hurt Sp. z o.o.");
        assertThat(s.getNip()).isEqualTo("5260250995");
        assertThat(s.isCustomer()).isTrue();
        assertThat(s.isSupplier()).isFalse();
        assertThat(s.getStatus()).isEqualTo("ACTIVE");
        assertThat(s.getPaymentTermDays()).isEqualTo(14);
        assertThat(s.getRefreshedAt()).isEqualTo(clock.instant().truncatedTo(ChronoUnit.MICROS));
        assertThat(CounterpartyRefs.address(s)).isEqualTo("ul. Długa 5, 80-001 Gdańsk");
        assertThat(rows(id)).isEqualTo(1);
        assertThat(counterparties.cached(seller, id)).isPresent();
    }

    @Test
    void secondResolveRefreshesNameAndTime() {
        UUID id = counterparty("Stara nazwa", "5260250995", true, false);
        counterparties.resolve(seller, id).orElseThrow();
        Instant first = clock.instant().truncatedTo(ChronoUnit.MICROS);
        clock.advance(Duration.ofHours(3));
        when(refs.counterparty(eq(seller), eq(id))).thenReturn(Optional.of(new CounterpartyData(id, "Nowa nazwa", null,
                "5260250995", "ul. Nowa 1", "00-950", "Warszawa", "PL", true, true, "ARCHIVED", 30)));

        CounterpartySnapshot s = counterparties.resolve(seller, id).orElseThrow();

        assertThat(s.getName()).isEqualTo("Nowa nazwa");
        assertThat(s.isSupplier()).isTrue();
        assertThat(s.getStatus()).isEqualTo("ARCHIVED");
        assertThat(s.getPaymentTermDays()).isEqualTo(30);
        assertThat(s.getRefreshedAt()).isAfter(first).isEqualTo(clock.instant().truncatedTo(ChronoUnit.MICROS));
        assertThat(rows(id)).isEqualTo(1);
        assertThat(counterparties.cached(seller, id).orElseThrow().getName()).isEqualTo("Nowa nazwa");
    }

    @Test
    void twoConcurrentFirstResolvesDoNotFail() throws Exception {
        UUID id = counterparty("Hurt", "5260250995", true, false);
        CyclicBarrier together = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Optional<CounterpartySnapshot>>> both = List.of(1, 2).stream().map(i -> pool.submit(() -> {
                together.await();
                return counterparties.resolve(seller, id);
            })).toList();

            for (Future<Optional<CounterpartySnapshot>> f : both) {
                assertThat(f.get()).isPresent();
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(rows(id)).isEqualTo(1);
    }

    @Test
    void unknownCounterpartyIsEmptyAndStoresNothing() {
        UUID id = UUID.randomUUID();
        when(refs.counterparty(eq(seller), eq(id))).thenReturn(Optional.empty());

        assertThat(counterparties.resolve(seller, id)).isEmpty();
        assertThat(rows(id)).isZero();
    }

    @Test
    void inventoryDownFallsBackToSnapshot() {
        UUID id = counterparty("Hurt", "5260250995", true, false);
        Instant stored = clock.instant().truncatedTo(ChronoUnit.MICROS);
        counterparties.resolve(seller, id).orElseThrow();
        clock.advance(Duration.ofDays(1));
        when(refs.counterparty(eq(seller), eq(id))).thenThrow(down());

        CounterpartySnapshot s = counterparties.resolve(seller, id).orElseThrow();

        assertThat(s.getName()).isEqualTo("Hurt");
        assertThat(s.getRefreshedAt()).isEqualTo(stored);
    }

    @Test
    void inventoryDownWithoutSnapshotIs503() {
        UUID id = UUID.randomUUID();
        when(refs.counterparty(eq(seller), eq(id))).thenThrow(down());

        assertThatThrownBy(() -> counterparties.resolve(seller, id)).isInstanceOf(DomainException.class)
                .satisfies(e -> {
                    assertThat(((DomainException) e).getCode()).isEqualTo("DEPENDENCY_UNAVAILABLE");
                    assertThat(((DomainException) e).getHttpStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                });
        assertThat(rows(id)).isZero();
    }

    @Test
    void otherDomainErrorsAreNotSwallowedByTheFallback() {
        UUID id = counterparty("Hurt", "5260250995", true, false);
        counterparties.resolve(seller, id).orElseThrow();
        when(refs.counterparty(eq(seller), eq(id))).thenThrow(new DomainException("BOOM", HttpStatus.CONFLICT, "boom"));

        assertThatThrownBy(() -> counterparties.resolve(seller, id)).isInstanceOf(DomainException.class)
                .hasMessage("boom");
    }

    @Test
    void snapshotCommittedEvenWhenCallerRollsBack() {
        UUID id = counterparty("Hurt", "5260250995", true, false);

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            counterparties.resolve(seller, id).orElseThrow();
            throw new IllegalStateException("caller fails after resolve");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(rows(id)).isEqualTo(1);
    }

    @Test
    void addressSkipsBlankParts() {
        CounterpartySnapshot s = new CounterpartySnapshot();
        assertThat(CounterpartyRefs.address(s)).isEmpty();
        s.setStreet(" ul. Długa 5 ");
        assertThat(CounterpartyRefs.address(s)).isEqualTo("ul. Długa 5");
        s.setCity("Gdańsk");
        assertThat(CounterpartyRefs.address(s)).isEqualTo("ul. Długa 5, Gdańsk");
        s.setPostalCode("80-001");
        assertThat(CounterpartyRefs.address(s)).isEqualTo("ul. Długa 5, 80-001 Gdańsk");
        s.setStreet(null);
        assertThat(CounterpartyRefs.address(s)).isEqualTo("80-001 Gdańsk");
        s.setPostalCode("");
        s.setCity(null);
        assertThat(CounterpartyRefs.address(s)).isEmpty();
    }
}
