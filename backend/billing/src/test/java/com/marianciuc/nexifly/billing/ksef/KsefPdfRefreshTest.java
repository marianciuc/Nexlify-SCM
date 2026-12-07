package com.marianciuc.nexifly.billing.ksef;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceDocuments;
import com.marianciuc.nexifly.commons.error.ConflictException;
import org.junit.jupiter.api.Test;

/** The PDF hook of an acceptance: one render, never a failure of the acceptance. */
class KsefPdfRefreshTest {

    final InvoiceDocuments documents = mock(InvoiceDocuments.class);
    final KsefPdfRefresh refresh = new KsefPdfRefresh(documents);
    final Invoice inv = new Invoice();
    final byte[] pdf = {1, 2, 3};

    @Test
    void drawsOnceAndStoresTheDrawnPdf() {
        when(documents.render(inv)).thenReturn(pdf);

        assertThat(refresh.afterAcceptance(inv)).isTrue();

        verify(documents).render(inv);
        verify(documents).save(inv, pdf);
    }

    @Test
    void aDomainErrorOfTheRendererIsNotTheAcceptancesFault() {
        inv.setNumber("FV/1");
        when(documents.render(inv)).thenThrow(new ConflictException("INVOICE_PDF_NOT_AVAILABLE", "no"));

        assertThat(refresh.afterAcceptance(inv)).isFalse();

        verify(documents, never()).save(any(), any());
    }

    @Test
    void anyOtherRuntimeErrorIsSwallowedToo() {
        inv.setNumber("FV/1");
        when(documents.render(inv)).thenThrow(new IllegalStateException("boom"));

        assertThat(refresh.afterAcceptance(inv)).isFalse();

        verify(documents, never()).save(any(), any());
    }
}
