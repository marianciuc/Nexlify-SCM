package com.marianciuc.nexifly.billing.ksef;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.UUID;

import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceDocuments;
import com.marianciuc.nexifly.commons.error.ConflictException;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** The PDF hook of an acceptance: after the commit, in a transaction of its own, never a failure of the acceptance. */
class KsefPdfRefreshTest {

    final InvoiceDocuments documents = mock(InvoiceDocuments.class);
    final KsefPdfRefresh refresh = new KsefPdfRefresh(documents);
    final Invoice inv = new Invoice();

    KsefPdfRefreshTest() {
        inv.setId(UUID.randomUUID());
        inv.setNumber("FV/1");
    }

    @Test
    void withoutATransactionItRefreshesAtOnce() {
        refresh.afterAcceptance(inv);

        verify(documents).refresh(inv.getId());
    }

    @Test
    void insideATransactionItWaitsForTheCommit() {
        TransactionSynchronizationManager.initSynchronization();
        try {
            refresh.afterAcceptance(inv);
            verify(documents, never()).refresh(inv.getId());

            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
            verify(documents).refresh(inv.getId());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void aDomainErrorOrAnyRuntimeErrorIsSwallowed() {
        doThrow(new ConflictException("INVOICE_PDF_NOT_AVAILABLE", "no")).when(documents).refresh(inv.getId());
        refresh.afterAcceptance(inv);

        doThrow(new IllegalStateException("boom")).when(documents).refresh(inv.getId());
        refresh.afterAcceptance(inv); // neither throws
    }
}
