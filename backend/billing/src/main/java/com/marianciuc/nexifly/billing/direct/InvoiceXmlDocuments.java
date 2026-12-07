package com.marianciuc.nexifly.billing.direct;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.List;

import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceDocument;
import com.marianciuc.nexifly.billing.invoice.InvoiceDocumentRepository;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Builder;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Schema;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3ValidationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The FA(3) document of a direct invoice (plan decision 2): built, validated against the XSD and stored
 * ({@code invoice_documents.doc_kind = 'XML'}, {@code invoices.xml_sha256} = hex SHA-256 of exactly these bytes) in
 * the transaction that issues the invoice, for every kind but PROFORMA. A document that does not validate fails the
 * issue with 422 {@code INVOICE_XML_INVALID}, which rolls the transaction back (no number consumed). The stored bytes
 * are never rebuilt; an invoice without them (seeded data) gets them built and stored on first read.
 */
@Slf4j
@Component
public class InvoiceXmlDocuments {

    private final InvoiceDocumentRepository documents;
    private final InvoiceRepository invoices;
    private final InvoiceAdvanceRepository advances;
    private final InventoryClient inventory;
    private final Fa3Mapper mapper;
    private final Clock clock;
    private final Fa3Builder builder;

    public InvoiceXmlDocuments(InvoiceDocumentRepository documents, InvoiceRepository invoices,
                               InvoiceAdvanceRepository advances, InventoryClient inventory, Fa3Mapper mapper,
                               Clock clock) {
        this.documents = documents;
        this.invoices = invoices;
        this.advances = advances;
        this.inventory = inventory;
        this.mapper = mapper;
        this.clock = clock;
        this.builder = new Fa3Builder(clock);
    }

    /** At issue: maps the just-saved invoice (with a ROZ's deductions, an advance's order snapshot) and stores it. */
    @Transactional(propagation = Propagation.MANDATORY)
    public byte[] issue(Invoice inv, List<InvoiceAdvance> deductions, InvoiceSource sourceOrNull) {
        return store(inv, mapper.map(inv, deductions, sourceOrNull));
    }

    /** Builds, validates and stores the document of {@code inv}; invalid → 422 {@code INVOICE_XML_INVALID}. */
    @Transactional(propagation = Propagation.MANDATORY)
    public byte[] store(Invoice inv, Fa3Invoice fa3) {
        if (inv.getKind() == InvoiceKind.PROFORMA) {
            throw DirectInvoiceErrors.xmlNotAvailable();
        }
        byte[] xml = builder.build(fa3);
        try {
            Fa3Schema.validate(xml);
        } catch (Fa3ValidationException e) {
            log.warn("FA(3) of invoice {} does not validate: {}", inv.getNumber(), e.violations());
            throw DirectInvoiceErrors.xmlInvalid(e.violations());
        }
        String sha256 = sha256(xml);
        InvoiceDocument doc = new InvoiceDocument();
        doc.setInvoiceId(inv.getId());
        doc.setDocKind(InvoiceDocument.XML);
        doc.setContent(xml);
        doc.setSha256(sha256);
        doc.setCreatedAt(clock.instant());
        documents.save(doc);
        inv.setXmlSha256(sha256);
        invoices.save(inv);
        return xml;
    }

    /** The stored document; built and stored now for an invoice that has none. PROFORMA → 404. */
    @Transactional
    public byte[] xml(Invoice inv) {
        if (inv.getKind() == InvoiceKind.PROFORMA) {
            throw DirectInvoiceErrors.xmlNotAvailable();
        }
        return documents.findById(new InvoiceDocument.Key(inv.getId(), InvoiceDocument.XML))
                .map(InvoiceDocument::getContent)
                .orElseGet(() -> {
                    InvoiceSource src = inv.getKind() == InvoiceKind.ADVANCE && inv.getSalesOrderId() != null
                            ? inventory.fetch(inv.getIssuerCompanyId(), inv.getSalesOrderId()) : null;
                    log.info("Building the missing FA(3) document of invoice {}", inv.getNumber());
                    return issue(inv, advances.findByInvoiceId(inv.getId()), src);
                });
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
