package com.marianciuc.nexifly.inventory.documents;

import java.lang.System.Logger.Level;
import java.util.UUID;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Port of {@code documents} towards the mix-up rules: an issue (WZ, RW, MM) refused for insufficient stock is remembered
 * although its posting rolls back. Implemented in {@code mixup}.
 */
public interface IssueRefusals {

    /** Must not block on the database of the caller's transaction (the implementation hands the write to its own thread). */
    void record(UUID companyId, UUID warehouseId, UUID productId, String documentType, int requested, int available);

    /**
     * Records the refusal once the posting transaction has rolled back (so the refusal never holds a second connection
     * while the posting still holds one and its locks), and never lets a failure of the recorder replace the business
     * error that is thrown. Without a transaction it records at once. Static on purpose: the port is called through its
     * Spring proxy.
     */
    static void recordQuietly(IssueRefusals port, UUID companyId, UUID warehouseId, UUID productId, String documentType,
                              int requested, int available) {
        if (port == null) {
            return;
        }
        Runnable record = () -> {
            try {
                port.record(companyId, warehouseId, productId, documentType, requested, available);
            } catch (RuntimeException e) {
                System.getLogger(IssueRefusals.class.getName()).log(Level.WARNING,
                        "Issue refusal of product " + productId + " not recorded: " + e.getMessage());
            }
        };
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            record.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) {
                    record.run();
                }
            }
        });
    }
}
