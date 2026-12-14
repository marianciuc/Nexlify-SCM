package com.marianciuc.nexifly.inventory.documents;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;

/**
 * Quantity and unit cost of one batch (cost layer) at a point in time, replayed from its batch card — vault note 34
 * §6 (ADR-027: specific identification, batch = FIFO layer; issues are valued at the cost of the batch the
 * allocation picked). Mirrors {@code StockLedger}: a receipt into a non-empty batch re-averages the layer cost, an
 * issue keeps it, a zero-quantity line (PZK) sets the new cost.
 */
final class LayerValuation {

    /** One batch-card line: signed quantity, balance after, unit cost recorded with the movement. */
    record Move(Instant at, int quantity, int balanceAfter, BigDecimal unitCost) {
    }

    record Layer(int quantity, BigDecimal unitCost) {

        BigDecimal value() {
            return unitCost.multiply(BigDecimal.valueOf(quantity)).setScale(2, RoundingMode.HALF_UP);
        }
    }

    private LayerValuation() {
    }

    /**
     * @param moves      batch card in chronological order
     * @param at         valuation instant (inclusive)
     * @param receivedAt receipt instant of the batch (used when the card is empty: seeded / imported stock)
     * @param onHand     current on-hand (fallback for an empty card)
     * @param unitCost   current unit cost (fallback for an empty card)
     */
    static Layer at(List<Move> moves, Instant at, Instant receivedAt, int onHand, BigDecimal unitCost) {
        if (moves.isEmpty()) {
            boolean present = receivedAt == null || !receivedAt.isAfter(at);
            return new Layer(present ? onHand : 0, cost(unitCost));
        }
        int qty = 0;
        BigDecimal cost = BigDecimal.ZERO;
        boolean any = false;
        for (Move m : moves) {
            if (m.at().isAfter(at)) {
                break;
            }
            any = true;
            BigDecimal moveCost = cost(m.unitCost());
            if (m.quantity() > 0) {
                int before = Math.max(0, qty);
                int after = before + m.quantity();
                cost = before == 0 ? moveCost
                        : cost.multiply(BigDecimal.valueOf(before)).add(moveCost.multiply(BigDecimal.valueOf(m.quantity())))
                        .divide(BigDecimal.valueOf(after), 4, RoundingMode.HALF_UP);
            } else if (m.quantity() == 0 || moveCost.signum() > 0) {
                cost = moveCost;
            }
            qty = m.balanceAfter();
        }
        if (!any) {
            return new Layer(0, BigDecimal.ZERO.setScale(4));
        }
        return new Layer(Math.max(0, qty), cost.setScale(4, RoundingMode.HALF_UP));
    }

    private static BigDecimal cost(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(4, RoundingMode.HALF_UP);
    }
}
