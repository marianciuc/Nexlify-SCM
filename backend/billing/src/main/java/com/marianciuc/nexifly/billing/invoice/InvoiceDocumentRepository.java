package com.marianciuc.nexifly.billing.invoice;

import org.springframework.data.jpa.repository.JpaRepository;

public interface InvoiceDocumentRepository extends JpaRepository<InvoiceDocument, InvoiceDocument.Key> {
}
