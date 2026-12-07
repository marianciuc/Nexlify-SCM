package com.marianciuc.nexifly.billing.invoice;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Renders and stores the invoice PDF; renders lazily for invoices that have none yet (e.g. seeded ones). */
@Service
@RequiredArgsConstructor
public class InvoiceDocuments {

    private final InvoiceDocumentRepository repository;
    private final InvoiceRepository invoices;
    private final InvoicePdfRenderer renderer;
    private final List<InvoicePdfPort> ports;
    private final Clock clock;

    /** Draws the PDF with the first port that supports the invoice, else with the marketplace renderer; stores nothing. */
    public byte[] render(Invoice invoice) {
        for (InvoicePdfPort port : ports) {
            if (port.supports(invoice)) {
                return port.render(invoice);
            }
        }
        Invoice corrected = invoice.getCorrectsInvoiceId() == null ? null
                : invoices.findById(invoice.getCorrectsInvoiceId()).orElse(null);
        return renderer.render(invoice, corrected);
    }

    @Transactional
    public byte[] store(Invoice invoice) {
        return save(invoice, render(invoice));
    }

    /** Keeps {@code pdf} as the invoice's PDF (replacing an older one). */
    @Transactional
    public byte[] save(Invoice invoice, byte[] pdf) {
        InvoiceDocument doc = new InvoiceDocument();
        doc.setInvoiceId(invoice.getId());
        doc.setDocKind(InvoiceDocument.PDF);
        doc.setContent(pdf);
        doc.setSha256(sha256(pdf));
        doc.setCreatedAt(clock.instant());
        repository.save(doc);
        return pdf;
    }

    @Transactional
    public byte[] pdf(Invoice invoice) {
        return repository.findById(new InvoiceDocument.Key(invoice.getId(), InvoiceDocument.PDF))
                .map(InvoiceDocument::getContent)
                .orElseGet(() -> store(invoice));
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
