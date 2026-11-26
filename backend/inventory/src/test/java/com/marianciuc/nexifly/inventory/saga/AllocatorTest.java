package com.marianciuc.nexifly.inventory.saga;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.inventory.stock.Batch;
import org.junit.jupiter.api.Test;

class AllocatorTest {

    static final LocalDate TODAY = LocalDate.of(2026, 11, 26);
    final UUID offer = UUID.randomUUID();
    final UUID w1 = UUID.randomUUID();
    final UUID w2 = UUID.randomUUID();

    Batch batch(UUID wh, int onHand, LocalDate expiry, int daysAgo) {
        Batch b = new Batch();
        b.setId(UUID.randomUUID());
        b.setOfferId(offer);
        b.setWarehouseId(wh);
        b.setBatchNo("B" + daysAgo);
        b.setOnHand(onHand);
        b.setExpiresAt(expiry);
        b.setReceivedAt(Instant.parse("2026-11-01T00:00:00Z").minusSeconds(daysAgo * 86400L));
        return b;
    }

    @Test
    void fefoTakesEarliestExpiryFirst() {
        Batch late = batch(w1, 10, TODAY.plusDays(200), 1);
        Batch early = batch(w1, 10, TODAY.plusDays(30), 5);
        var r = Allocator.allocate(List.of(new Allocator.Demand(offer, 12, "FEFO", 7)), List.of(late, early), List.of(w1), TODAY);
        assertThat(r.ok()).isTrue();
        assertThat(r.picks().getFirst().batch()).isSameAs(early);
        assertThat(r.picks().getFirst().qty()).isEqualTo(10);
        assertThat(r.picks().get(1).qty()).isEqualTo(2);
    }

    @Test
    void fifoTakesOldestReceiptFirst() {
        Batch newer = batch(w1, 10, null, 1);
        Batch older = batch(w1, 10, null, 9);
        var r = Allocator.allocate(List.of(new Allocator.Demand(offer, 5, "FIFO", 0)), List.of(newer, older), List.of(w1), TODAY);
        assertThat(r.picks().getFirst().batch()).isSameAs(older);
    }

    @Test
    void skipsBatchesBelowMinimumShelfLife() {
        Batch expiring = batch(w1, 10, TODAY.plusDays(3), 5);
        var r = Allocator.allocate(List.of(new Allocator.Demand(offer, 5, "FEFO", 7)), List.of(expiring), List.of(w1), TODAY);
        assertThat(r.ok()).isFalse();
        assertThat(r.missing()).containsEntry(offer, 0);
    }

    @Test
    void prefersOneWarehouseCoveringEverythingElseSplits() {
        Batch a = batch(w1, 5, null, 1);
        Batch b = batch(w2, 20, null, 1);
        var single = Allocator.allocate(List.of(new Allocator.Demand(offer, 10, "FIFO", 0)), List.of(a, b), List.of(w1, w2), TODAY);
        assertThat(single.picks()).hasSize(1);
        assertThat(single.picks().getFirst().batch()).isSameAs(b);

        var split = Allocator.allocate(List.of(new Allocator.Demand(offer, 22, "FIFO", 0)), List.of(a, b), List.of(w1, w2), TODAY);
        assertThat(split.ok()).isTrue();
        assertThat(split.picks()).extracting(Allocator.Pick::qty).containsExactly(20, 2);
    }

    @Test
    void shortageReportsAvailable() {
        var r = Allocator.allocate(List.of(new Allocator.Demand(offer, 50, "FIFO", 0)),
                List.of(batch(w1, 5, null, 1), batch(w2, 7, null, 1)), List.of(w1, w2), TODAY);
        assertThat(r.ok()).isFalse();
        assertThat(r.missing()).containsEntry(offer, 12);
        assertThat(r.picks()).isEmpty();
    }
}
