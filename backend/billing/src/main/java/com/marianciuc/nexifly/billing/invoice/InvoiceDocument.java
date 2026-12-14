package com.marianciuc.nexifly.billing.invoice;

import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Rendered PDF kept with the invoice (vault 11 §5: {@code invoice_documents(content bytea, sha256)}). */
@Entity
@Table(name = "invoice_documents")
@IdClass(InvoiceDocument.Key.class)
@Getter
@Setter
@NoArgsConstructor
public class InvoiceDocument {

    public static final String PDF = "PDF";
    public static final String XML = "XML";
    public static final String UPO = "UPO";

    @Id
    @Column(name = "invoice_id")
    private UUID invoiceId;
    @Id
    @Column(name = "doc_kind")
    private String docKind;
    private byte[] content;
    private String sha256;
    @Column(name = "rendered_from")
    private String renderedFrom;
    @Column(name = "created_at")
    private Instant createdAt;

    @lombok.Data
    @NoArgsConstructor
    @lombok.AllArgsConstructor
    public static class Key implements Serializable {
        private UUID invoiceId;
        private String docKind;
    }
}
