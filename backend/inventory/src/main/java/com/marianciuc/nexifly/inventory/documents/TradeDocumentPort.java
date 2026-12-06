package com.marianciuc.nexifly.inventory.documents;

import java.util.List;

/**
 * Port of {@code documents} towards direct sales and purchases (implemented in {@code trade}). Called by
 * {@link StockDocumentService}, inside the transaction of the document, and only for a document linked to a sales or
 * purchase order. An exception from any method rolls the whole operation back.
 *
 * <p>All calls run inside the transaction of the document, after the batch row locks of the operation are held:
 * implementations must not take locks in an order that conflicts with them.
 *
 * <p>The {@code lines} per call:
 * <ul>
 *   <li>{@code beforeSave} on a draft save: lines as entered (unit as typed, unresolved product, no batch id);</li>
 *   <li>{@code beforeSave} on posting: lines resolved and converted to base units, with their batch;</li>
 *   <li>{@code onPosted}: the posted lines, in base units;</li>
 *   <li>{@code onReversed}: the document is already CANCELLED; the lines are the stored ones, in base units.</li>
 * </ul>
 */
public interface TradeDocumentPort {

    /** A linked draft is saved, or posted (lines built, stock effects booked, status still DRAFT). May veto by throwing. */
    void beforeSave(StockDocument doc, List<StockDocumentLine> lines);

    /** A linked document has just been posted (status POSTED, number issued). */
    void onPosted(StockDocument doc, List<StockDocumentLine> lines);

    /** A posted linked document has just been reversed (status CANCELLED, stock effects undone). */
    void onReversed(StockDocument doc, List<StockDocumentLine> lines);
}
