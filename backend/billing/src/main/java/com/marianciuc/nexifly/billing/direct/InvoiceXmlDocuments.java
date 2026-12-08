package com.marianciuc.nexifly.billing.direct;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceDocument;
import com.marianciuc.nexifly.billing.invoice.InvoiceDocumentRepository;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Builder;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.OrderValue;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Orders;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Schema;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3ValidationException;
import jakarta.persistence.EntityManager;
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
    private final EntityManager em;
    private final Clock clock;
    private final Fa3Builder builder;

    public InvoiceXmlDocuments(InvoiceDocumentRepository documents, InvoiceRepository invoices,
                               InvoiceAdvanceRepository advances, InventoryClient inventory, Fa3Mapper mapper,
                               EntityManager em, Clock clock) {
        this.documents = documents;
        this.invoices = invoices;
        this.advances = advances;
        this.inventory = inventory;
        this.mapper = mapper;
        this.em = em;
        this.clock = clock;
        this.builder = new Fa3Builder(clock);
    }

    /**
     * At issue: maps the just-saved invoice (with a ROZ's deductions; an advance's order from the snapshot; a KOR_ZAL's
     * order from its advance's stored document) and stores it.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public byte[] issue(Invoice inv, List<InvoiceAdvance> deductions, InvoiceSource sourceOrNull) {
        return issue(inv, deductions, sourceOrNull, null);
    }

    /**
     * As {@link #issue(Invoice, List, InvoiceSource)}; a KOR_ZAL whose advance has no stored document yet takes the
     * advance's order from {@code advanceOrder} (a snapshot the caller asked before the company lock: no HTTP call
     * while a money lock is held, WS-4 plan decision 3) instead of asking inventory. {@code null} → asks inventory.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public byte[] issue(Invoice inv, List<InvoiceAdvance> deductions, InvoiceSource sourceOrNull,
                        Supplier<InvoiceSource> advanceOrder) {
        OrderValue order = "KOR_ZAL".equals(inv.getFaKind()) ? declaredOrder(inv.getCorrectsInvoiceId(), advanceOrder)
                : sourceOrNull == null ? null : Fa3Mapper.order(sourceOrNull);
        return store(inv, mapper.map(inv, deductions, order));
    }

    /**
     * The order an advance declared in its stored FA(3) document (the immutable record a KOR_ZAL repeats); an
     * advance without a stored document gets it built first (the lazy path: the order from {@code advanceOrder}, else
     * from inventory).
     */
    private OrderValue declaredOrder(UUID advanceId, Supplier<InvoiceSource> advanceOrder) {
        Invoice advance = invoices.findById(advanceId).orElseThrow(
                () -> new IllegalStateException("Advance " + advanceId + " of a correction not found"));
        byte[] stored = xml(advance, advanceOrder);
        try {
            return Fa3Orders.read(stored);
        } catch (RuntimeException e) { // unreadable XML, an unknown P_12Z code, a malformed amount
            log.warn("Stored FA(3) document of advance {} cannot be read: {}", advance.getNumber(),
                    e.getClass().getSimpleName());
            throw DirectInvoiceErrors.xmlInvalid(List.of("The stored FA(3) document of advance invoice "
                    + advance.getNumber() + " cannot be read, so its order cannot be repeated in the correction"));
        }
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
        em.persist(doc); // an INSERT only: stored bytes are never updated (a second one fails on the primary key)
        inv.setXmlSha256(sha256);
        return xml;
    }

    /**
     * The stored document; built and stored now for an invoice that has none (PROFORMA → 404). The build runs under
     * a row lock on the invoice and re-checks after taking it, so two concurrent first reads store one document and
     * return the same bytes.
     */
    @Transactional
    public byte[] xml(Invoice inv) {
        return xml(inv, null);
    }

    /** As {@link #xml(Invoice)}; an advance's missing document is built from {@code orderOrNull} when given. */
    private byte[] xml(Invoice inv, Supplier<InvoiceSource> orderOrNull) {
        if (inv.getKind() == InvoiceKind.PROFORMA) {
            throw DirectInvoiceErrors.xmlNotAvailable();
        }
        InvoiceDocument.Key key = new InvoiceDocument.Key(inv.getId(), InvoiceDocument.XML);
        java.util.Optional<InvoiceDocument> stored = documents.findById(key);
        if (stored.isPresent()) {
            return stored.get().getContent();
        }
        // row lock only (no refresh: a caller's pending changes to the managed invoice must survive)
        em.createNativeQuery("SELECT id FROM invoices WHERE id = :id FOR UPDATE").setParameter("id", inv.getId())
                .getResultList();
        return documents.findById(key)
                .map(InvoiceDocument::getContent)
                .orElseGet(() -> {
                    InvoiceSource src = inv.getKind() != InvoiceKind.ADVANCE || inv.getSalesOrderId() == null ? null
                            : orderOrNull != null ? orderOrNull.get()
                            : inventory.fetch(inv.getIssuerCompanyId(), inv.getSalesOrderId());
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
