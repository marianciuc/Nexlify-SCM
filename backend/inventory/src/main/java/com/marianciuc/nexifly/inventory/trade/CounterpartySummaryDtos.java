package com.marianciuc.nexifly.inventory.trade;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Counterparty card summary (WS-2). */
public final class CounterpartySummaryDtos {

    private CounterpartySummaryDtos() {
    }

    /** A stock document of the counterparty. */
    public record DocRef(String id, String number, String type, String status, LocalDate docDate) {
    }

    /** A sales ({@code SALES}) or purchase ({@code PURCHASE}) order of the counterparty. */
    public record OrderRef(String id, String number, String kind, String status, LocalDate orderDate) {
    }

    public record CounterpartySummary(UUID counterpartyId, long openSalesOrders, long openPurchaseOrders,
                                      BigDecimal turnoverNet12m, List<DocRef> lastDocuments, List<OrderRef> lastOrders) {
    }
}
