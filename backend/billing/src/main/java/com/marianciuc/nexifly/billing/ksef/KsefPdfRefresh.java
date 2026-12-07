package com.marianciuc.nexifly.billing.ksef;

import com.marianciuc.nexifly.billing.common.BillingErrors;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceDocuments;
import com.marianciuc.nexifly.billing.invoice.InvoicePdfRenderer;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.commons.error.DomainException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Re-renders the PDF of an invoice KSeF just accepted (its KSeF number and QR code go on it), inside the transaction
 * that records the acceptance. Never fails the acceptance: a renderer that cannot draw the invoice yet ({@code 409
 * INVOICE_PDF_NOT_AVAILABLE}, the direct kinds until their PDF exists) is logged at DEBUG, anything else at WARN with
 * the exception class only. The renderer is tried first, outside {@link InvoiceDocuments#store}'s transactional proxy,
 * so that a refusal never marks the acceptance's transaction rollback-only; only a drawable invoice is stored.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class KsefPdfRefresh {

    private final InvoicePdfRenderer renderer;
    private final InvoiceDocuments documents;
    private final InvoiceRepository invoices;

    /** @return whether a new PDF was stored */
    public boolean afterAcceptance(Invoice inv) {
        Invoice corrected = inv.getCorrectsInvoiceId() == null ? null
                : invoices.findById(inv.getCorrectsInvoiceId()).orElse(null);
        try {
            renderer.render(inv, corrected);
        } catch (DomainException e) {
            if (BillingErrors.INVOICE_PDF_NOT_AVAILABLE.equals(e.getCode())) {
                log.debug("No PDF re-rendered for {} invoice {} after KSeF acceptance: not available yet",
                        inv.getKind(), inv.getNumber());
            } else {
                log.warn("PDF of invoice {} not re-rendered after KSeF acceptance: {}", inv.getNumber(), e.getCode());
            }
            return false;
        } catch (RuntimeException e) {
            log.warn("PDF of invoice {} not re-rendered after KSeF acceptance: {}", inv.getNumber(),
                    e.getClass().getSimpleName());
            return false;
        }
        documents.store(inv);
        return true;
    }
}
