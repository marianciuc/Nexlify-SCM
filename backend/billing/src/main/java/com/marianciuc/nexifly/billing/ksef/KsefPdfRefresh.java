package com.marianciuc.nexifly.billing.ksef;

import java.util.UUID;

import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceDocuments;
import com.marianciuc.nexifly.commons.error.DomainException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Draws the PDF of an invoice KSeF just accepted again (its KSeF number and QR code go on it). It runs after the
 * transaction that records the acceptance has committed, in a transaction of its own ({@link InvoiceDocuments#refresh}),
 * so nothing it does can mark the acceptance's transaction rollback-only or undo it. A failure is only logged (the
 * error code or the exception class); the stored PDF then carries the old freshness marker, so the next request for
 * the PDF draws it again from the accepted state.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class KsefPdfRefresh {

    private final InvoiceDocuments documents;

    public void afterAcceptance(Invoice inv) {
        UUID id = inv.getId();
        String number = inv.getNumber();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    refresh(id, number);
                }
            });
        } else {
            refresh(id, number);
        }
    }

    private void refresh(UUID id, String number) {
        try {
            documents.refresh(id);
        } catch (DomainException e) {
            log.warn("PDF of invoice {} not re-rendered after KSeF acceptance: {}", number, e.getCode());
        } catch (RuntimeException e) {
            log.warn("PDF of invoice {} not re-rendered after KSeF acceptance: {}", number, e.getClass().getSimpleName());
        }
    }
}
