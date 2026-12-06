package com.marianciuc.nexifly.inventory.documents;

import java.lang.System.Logger.Level;
import java.util.UUID;

/**
 * Port of {@code documents} towards the mix-up rules: an issue (WZ, RW, MM) refused for insufficient stock is remembered
 * although its posting rolls back. Implemented in {@code mixup}, in a transaction of its own.
 */
public interface IssueRefusals {

    void record(UUID companyId, UUID warehouseId, UUID productId, String documentType, int requested, int available);

    /**
     * Records the refusal and never lets a failure of the recorder replace the business error that is about to be
     * thrown. Static on purpose: it must call the port through the Spring proxy that opens the new transaction.
     */
    static void recordQuietly(IssueRefusals port, UUID companyId, UUID warehouseId, UUID productId, String documentType,
                              int requested, int available) {
        if (port == null) {
            return;
        }
        try {
            port.record(companyId, warehouseId, productId, documentType, requested, available);
        } catch (RuntimeException e) {
            System.getLogger(IssueRefusals.class.getName()).log(Level.WARNING,
                    "Issue refusal of product " + productId + " not recorded: " + e.getMessage());
        }
    }
}
