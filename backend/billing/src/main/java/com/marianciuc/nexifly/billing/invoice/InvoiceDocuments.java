package com.marianciuc.nexifly.billing.invoice;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Renders and stores the invoice PDF; renders lazily for invoices that have none yet (e.g. seeded ones). The PDF of an
 * invoice whose {@link InvoicePdfPort} reports a freshness marker (the direct kinds) is kept together with the marker
 * of the state it was drawn from and served only while it matches: it is drawn again under the invoice's row lock when
 * it does not, so a PDF drawn while KSeF had not answered never outlives the answer. Other PDFs are served as stored.
 */
@Service
@RequiredArgsConstructor
public class InvoiceDocuments {

    private final InvoiceDocumentRepository repository;
    private final InvoiceRepository invoices;
    private final InvoicePdfRenderer renderer;
    private final List<InvoicePdfPort> ports;
    private final EntityManager em;
    private final Clock clock;

    private InvoicePdfPort port(Invoice invoice) {
        return ports.stream().filter(p -> p.supports(invoice)).findFirst().orElse(null);
    }

    /** Refuses the current user an invoice a port guards (direct invoices: the roles and the company of its XML). */
    public void checkAccess(Invoice invoice) {
        InvoicePdfPort port = port(invoice);
        if (port != null) {
            port.checkAccess(invoice);
        }
    }

    /** Whether the current user may read the invoice: {@link #checkAccess} would not refuse it. */
    public boolean readable(Invoice invoice) {
        InvoicePdfPort port = port(invoice);
        return port == null || port.readable(invoice);
    }

    /** Draws the PDF with the first port that supports the invoice, else with the marketplace renderer; stores nothing. */
    public byte[] render(Invoice invoice) {
        InvoicePdfPort port = port(invoice);
        if (port != null) {
            return port.render(invoice);
        }
        Invoice corrected = invoice.getCorrectsInvoiceId() == null ? null
                : invoices.findById(invoice.getCorrectsInvoiceId()).orElse(null);
        return renderer.render(invoice, corrected);
    }

    @Transactional
    public byte[] store(Invoice invoice) {
        return save(invoice, render(invoice));
    }

    /** Keeps {@code pdf} as the invoice's PDF, replacing an older one, with the marker of the invoice's state. */
    @Transactional
    public byte[] save(Invoice invoice, byte[] pdf) {
        InvoicePdfPort port = port(invoice);
        if (port == null) {
            InvoiceDocument doc = new InvoiceDocument();
            doc.setInvoiceId(invoice.getId());
            doc.setDocKind(InvoiceDocument.PDF);
            doc.setContent(pdf);
            doc.setSha256(sha256(pdf));
            doc.setCreatedAt(clock.instant());
            repository.save(doc);
            return pdf;
        }
        // one statement: two writers of the first row cannot fail each other
        em.createNativeQuery("""
                INSERT INTO invoice_documents (invoice_id, doc_kind, content, sha256, created_at, rendered_from)
                VALUES (:id, 'PDF', :content, :sha, :at, CAST(:marker AS VARCHAR))
                ON CONFLICT (invoice_id, doc_kind) DO UPDATE SET content = EXCLUDED.content, sha256 = EXCLUDED.sha256,
                    created_at = EXCLUDED.created_at, rendered_from = EXCLUDED.rendered_from""")
                .setParameter("id", invoice.getId())
                .setParameter("content", pdf)
                .setParameter("sha", sha256(pdf))
                .setParameter("at", java.sql.Timestamp.from(clock.instant()))
                .setParameter("marker", port.freshness(invoice))
                .executeUpdate();
        return pdf;
    }

    @Transactional
    public byte[] pdf(Invoice invoice) {
        InvoiceDocument.Key key = new InvoiceDocument.Key(invoice.getId(), InvoiceDocument.PDF);
        InvoicePdfPort port = port(invoice);
        Optional<InvoiceDocument> stored = repository.findById(key);
        if (port == null) {
            return stored.map(InvoiceDocument::getContent).orElseGet(() -> store(invoice));
        }
        if (stored.isPresent() && port.freshness(invoice).equals(stored.get().getRenderedFrom())) {
            return stored.get().getContent();
        }
        // stale or missing: under the invoice's row lock, on its current state (the one this request loaded may be old)
        lock(invoice.getId());
        em.refresh(invoice);
        stored.ifPresent(em::refresh);
        if (stored.isPresent() && port.freshness(invoice).equals(stored.get().getRenderedFrom())) {
            return stored.get().getContent();
        }
        return store(invoice);
    }

    /**
     * Draws the PDF of an invoice again from its committed state and stores it, in a transaction of its own (a failure
     * rolls back only this one). For the acceptance hook, after the acceptance is committed.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void refresh(UUID invoiceId) {
        Invoice invoice = invoices.findById(invoiceId).orElse(null);
        if (invoice == null) {
            return;
        }
        lock(invoiceId);
        em.refresh(invoice);
        store(invoice);
    }

    private void lock(UUID invoiceId) {
        em.createNativeQuery("SELECT id FROM invoices WHERE id = :id FOR UPDATE").setParameter("id", invoiceId)
                .getResultList();
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
