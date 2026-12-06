package com.marianciuc.nexifly.inventory.documents;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.inventory.documents.StockLedger.Booking;
import com.marianciuc.nexifly.inventory.documents.StockLedger.Locked;
import com.marianciuc.nexifly.inventory.documents.StockLedger.Receipt;
import com.marianciuc.nexifly.inventory.location.LocationItBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** A first receipt must not fail when the stock-level row appears meanwhile (the bounds PUT creates it). */
class StockLedgerLevelRowIT extends LocationItBase {

    @Autowired
    StockLedger ledger;
    @Autowired
    TransactionTemplate tx;

    @Test
    void receiptSurvivesAStockLevelRowCreatedAfterThePreload() throws Exception {
        newCompany(false);
        UUID p = product("LR-1");
        tx.executeWithoutResult(status -> {
            Locked locked = ledger.lockOffers(List.of(p));
            ledger.prepareReceipts(locked, company, whId, List.of(p)); // no level row known yet
            jdbc.update("INSERT INTO stock_levels (id, offer_id, warehouse_id) VALUES (?, ?, ?)", UUID.randomUUID(), p, whId);
            ledger.receive(locked, new Receipt(company, p, whId, "LR", null, null, 3, BigDecimal.ONE, "PZ 1", ""),
                    new Booking("PZ 1", "PZ", Instant.now(), "x", "x"));
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_levels WHERE offer_id = ?", Integer.class, p)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT on_hand FROM batches WHERE offer_id = ?", Integer.class, p)).isEqualTo(3);
    }
}
