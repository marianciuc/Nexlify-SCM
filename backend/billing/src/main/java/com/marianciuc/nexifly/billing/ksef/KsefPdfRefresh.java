package com.marianciuc.nexifly.billing.ksef;

import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceDocuments;
import com.marianciuc.nexifly.commons.error.DomainException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Re-renders the PDF of an invoice KSeF just accepted (its KSeF number and QR code go on it), inside the transaction
 * that records the acceptance. Never fails the acceptance: the PDF is drawn once, outside {@link InvoiceDocuments}'s
 * transactional methods, so a renderer that fails cannot mark the acceptance's transaction rollback-only; only a
 * drawn PDF is stored. A failure is logged at WARN with the error code or the exception class only, and the PDF
 * stored before stays as it was.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class KsefPdfRefresh {

    private final InvoiceDocuments documents;

    /** @return whether a new PDF was stored */
    public boolean afterAcceptance(Invoice inv) {
        byte[] pdf;
        try {
            pdf = documents.render(inv);
        } catch (DomainException e) {
            log.warn("PDF of invoice {} not re-rendered after KSeF acceptance: {}", inv.getNumber(), e.getCode());
            return false;
        } catch (RuntimeException e) {
            log.warn("PDF of invoice {} not re-rendered after KSeF acceptance: {}", inv.getNumber(),
                    e.getClass().getSimpleName());
            return false;
        }
        documents.save(inv, pdf);
        return true;
    }
}
