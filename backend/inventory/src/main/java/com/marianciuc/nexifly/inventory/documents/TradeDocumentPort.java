package com.marianciuc.nexifly.inventory.documents;

import java.util.List;

/**
 * Port of {@code documents} towards direct sales and purchases (implemented in {@code trade}). Called by
 * {@link StockDocumentService}, inside the transaction of the document, and only for a document linked to a sales or
 * purchase order. An exception from any method rolls the whole operation back.
 */
public interface TradeDocumentPort {

    /** A linked draft is saved, or posted (lines built, stock effects booked, status still DRAFT). May veto by throwing. */
    void beforeSave(StockDocument doc, List<StockDocumentLine> lines);

    /** A linked document has just been posted (status POSTED, number issued). */
    void onPosted(StockDocument doc, List<StockDocumentLine> lines);

    /** A posted linked document has just been reversed (status CANCELLED, stock effects undone). */
    void onReversed(StockDocument doc, List<StockDocumentLine> lines);
}
