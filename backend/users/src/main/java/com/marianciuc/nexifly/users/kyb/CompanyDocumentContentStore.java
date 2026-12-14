package com.marianciuc.nexifly.users.kyb;

import java.util.Optional;
import java.util.UUID;

/**
 * Storage port of KYB document bytes (vault 37 §3.1: {@code company_documents.content bytea}). The metadata row
 * ({@code CompanyDocument}) is owned by JPA; {@link JdbcCompanyDocumentContentStore} writes only the {@code content}
 * column of that row, so listing documents never loads files. An object-store adapter (S3 / MinIO, key
 * {@code kyb/<companyId>/<documentId>}) can implement the same port; access rules stay in {@link KybDocumentService}.
 */
public interface CompanyDocumentContentStore {

    /** Stores the bytes of an existing (flushed) document row, replacing earlier content. */
    void put(UUID documentId, byte[] content);

    /** @return the stored bytes, empty when the row has none (uploaded before V12) */
    Optional<byte[]> load(UUID documentId);

    /** Records an officer download in {@code document_access_log} (vault 37 §10 A01). */
    void logAccess(UUID documentId, UUID userId);
}
