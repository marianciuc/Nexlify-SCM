package com.marianciuc.nexifly.users.kyb;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.web.ProblemDetails;
import com.marianciuc.nexifly.users.kyb.KybDocumentService.DocumentFile;
import com.marianciuc.nexifly.users.kyb.KybDtos.CompanyVerification;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;

/**
 * KYB document files (vault 37 §7, map §14.10). Company side under {@code /companies/me} (tenant = JWT claim
 * {@code company_id}, COMPANY_ADMIN): multipart upload (parts {@code type}, {@code file}), download, withdraw.
 * Officer side: download through the case ({@code VERIFICATION_OFFICER} only, vault 37 §10 A01), logged per view.
 * Downloads are {@code attachment}, {@code nosniff}, private, ETag = SHA-256.
 */
@RestController
public class KybDocumentsController {

    private static final String ADMIN = "hasRole('COMPANY_ADMIN')";

    private final KybDocumentService documents;

    public KybDocumentsController(KybDocumentService documents) {
        this.documents = documents;
    }

    /** Multipart upload (parts type and file): PDF/JPEG/PNG by signature, at most 10 MB; replaces the same type. */
    @PostMapping(path = "/api/v1/companies/me/verification/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(ADMIN)
    public CompanyVerification upload(@RequestParam(name = "type", required = false) String type,
                                      @RequestPart(name = "file", required = false) MultipartFile file) {
        byte[] bytes = null;
        String name = null;
        if (file != null) {
            name = file.getOriginalFilename();
            try {
                bytes = file.getBytes();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return documents.upload(TenantContext.requireCompanyId(), type, name, bytes);
    }

    /** The company's own stored file (attachment). */
    @GetMapping("/api/v1/companies/me/verification/documents/{type}/file")
    @PreAuthorize(ADMIN)
    public ResponseEntity<byte[]> companyFile(@PathVariable String type) {
        return send(documents.companyFile(TenantContext.requireCompanyId(), type));
    }

    /** Withdraws an uploaded document that is not accepted yet (409 DOCUMENT_ACCEPTED otherwise). */
    @DeleteMapping("/api/v1/companies/me/verification/documents/{type}")
    @PreAuthorize(ADMIN)
    public CompanyVerification delete(@PathVariable String type) {
        return documents.delete(TenantContext.requireCompanyId(), type);
    }

    /** Officer download of a case document; every view is written to document_access_log. */
    @GetMapping("/api/v1/verification/cases/{caseId}/documents/{documentId}")
    @PreAuthorize("hasRole('VERIFICATION_OFFICER')")
    public ResponseEntity<byte[]> caseFile(@PathVariable UUID caseId, @PathVariable UUID documentId) {
        return send(documents.caseFile(caseId, documentId));
    }

    private static ResponseEntity<byte[]> send(DocumentFile f) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(f.mime()))
                .contentLength(f.content().length)
                .cacheControl(CacheControl.noStore().cachePrivate())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(f.fileName(), java.nio.charset.StandardCharsets.UTF_8).build().toString())
                .eTag("\"" + f.sha256() + "\"")
                .body(f.content());
    }

    /** 413 for a multipart body above {@code spring.servlet.multipart.max-file-size} (10 MB). */
    @RestControllerAdvice
    @Order(Ordered.HIGHEST_PRECEDENCE)
    public static class UploadLimitAdvice {

        @ExceptionHandler(MaxUploadSizeExceededException.class)
        public ResponseEntity<ProblemDetail> tooLarge(MaxUploadSizeExceededException ex) {
            return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).body(ProblemDetails.of(
                    HttpStatus.CONTENT_TOO_LARGE, "DOCUMENT_TOO_LARGE", "A document may have at most 10 MB", List.of()));
        }
    }
}
