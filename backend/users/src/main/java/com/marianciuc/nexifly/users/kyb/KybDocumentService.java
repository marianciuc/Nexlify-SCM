package com.marianciuc.nexifly.users.kyb;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.users.domain.CompanyDocument;
import com.marianciuc.nexifly.users.domain.Repositories.CompanyDocumentRepository;
import com.marianciuc.nexifly.users.domain.Repositories.CompanyRepository;
import com.marianciuc.nexifly.users.domain.Repositories.VerificationCaseRepository;
import com.marianciuc.nexifly.users.domain.VerificationCase;
import com.marianciuc.nexifly.users.kyb.KybDtos.CompanyVerification;
import com.marianciuc.nexifly.users.support.AuditLog;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * KYB document files (vault 37 §3.1, §7, §10). Upload: multipart, PDF/JPEG/PNG ≤ 10 MB, the type is taken from the
 * file signature ({@link DocumentSignature}, an {@code .exe} renamed to {@code .pdf} → 415), bytes stored with their
 * SHA-256 through {@link CompanyDocumentContentStore}. Access (A01): the company's own {@code COMPANY_ADMIN} (tenant
 * from the JWT, a foreign document is unreachable by construction) and the {@code VERIFICATION_OFFICER} through the
 * case; every officer download is written to {@code document_access_log} and the audit log.
 */
@Service
public class KybDocumentService {

    /** vault 37 §3.1 and {@code company_documents.size_bytes} CHECK; also {@code spring.servlet.multipart.max-file-size}. */
    public static final long MAX_BYTES = 10_485_760L;
    static final int MAX_FILE_NAME = 200;

    /** A stored file ready to be sent. */
    public record DocumentFile(UUID id, String fileName, String mime, String sha256, byte[] content) {
    }

    private final CompanyRepository companies;
    private final VerificationCaseRepository cases;
    private final CompanyDocumentRepository documents;
    private final CompanyDocumentContentStore contents;
    private final KybService kyb;
    private final AuditLog audit;
    private final Clock clock;

    public KybDocumentService(CompanyRepository companies, VerificationCaseRepository cases,
                              CompanyDocumentRepository documents, CompanyDocumentContentStore contents, KybService kyb,
                              AuditLog audit, Clock clock) {
        this.companies = companies;
        this.cases = cases;
        this.documents = documents;
        this.contents = contents;
        this.kyb = kyb;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public CompanyVerification upload(UUID companyId, String type, String fileName, byte[] content) {
        if (type == null || !KybService.COMPANY_DOC_TYPES.contains(type)) {
            throw new DomainException("DOCUMENT_TYPE_NOT_ALLOWED", HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                    "Document type " + type + " is not accepted");
        }
        if (content == null || content.length == 0) {
            throw new ValidationException("DOCUMENT_FILE_REQUIRED", "A non-empty file (part 'file') is required");
        }
        if (content.length > MAX_BYTES) {
            throw new DomainException("DOCUMENT_TOO_LARGE", HttpStatus.CONTENT_TOO_LARGE,
                    "A document may have at most 10 MB");
        }
        String mime = DocumentSignature.detect(content).orElseThrow(() -> new DomainException(
                "DOCUMENT_TYPE_NOT_ALLOWED", HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                "Only PDF, JPG and PNG files are accepted (checked by file content)"));
        companies.findById(companyId).orElseThrow(() -> new NotFoundException("COMPANY_NOT_FOUND", "Company not found"));
        String name = safeFileName(fileName, mime);
        CompanyDocument d = documents.findByCompanyIdAndType(companyId, type).orElseGet(() -> {
            CompanyDocument n = new CompanyDocument();
            n.setId(UUID.randomUUID());
            n.setCompanyId(companyId);
            n.setType(type);
            return n;
        });
        d.setStatus("UPLOADED");
        d.setFileName(name);
        d.setSizeBytes((long) content.length);
        d.setMime(mime);
        d.setSha256(sha256(content));
        d.setNote(null);
        d.setAddedAt(clock.instant());
        cases.findFirstByCompanyIdOrderBySubmittedAtDesc(companyId).filter(VerificationCase::isOpen)
                .ifPresent(v -> d.setCaseId(v.getId()));
        documents.saveAndFlush(d);
        contents.put(d.getId(), content);
        audit.record("kyb.document.upload", type + " " + name + " sha256=" + d.getSha256());
        return kyb.companyVerification(companyId);
    }

    /** The company's own document of {@code type} (COMPANY_ADMIN). */
    @Transactional(readOnly = true)
    public DocumentFile companyFile(UUID companyId, String type) {
        CompanyDocument d = documents.findByCompanyIdAndType(companyId, type == null ? "" : type)
                .orElseThrow(KybDocumentService::notFound);
        return file(d);
    }

    /** Officer download through the case (vault 37 §7); logged per view. */
    @Transactional
    public DocumentFile caseFile(UUID caseId, UUID documentId) {
        VerificationCase v = cases.findById(caseId)
                .orElseThrow(() -> new NotFoundException("KYB_CASE_NOT_FOUND", "Verification case not found"));
        CompanyDocument d = documents.findById(documentId).filter(doc -> doc.getCompanyId().equals(v.getCompanyId()))
                .orElseThrow(KybDocumentService::notFound);
        DocumentFile f = file(d);
        contents.logAccess(d.getId(), TenantContext.require().userId());
        audit.record("kyb.document.view", d.getType() + " " + d.getId() + " case " + caseId);
        return f;
    }

    /** Withdraws an uploaded (not yet accepted) document of the company. */
    @Transactional
    public CompanyVerification delete(UUID companyId, String type) {
        CompanyDocument d = documents.findByCompanyIdAndType(companyId, type == null ? "" : type)
                .orElseThrow(KybDocumentService::notFound);
        if ("ACCEPTED".equals(d.getStatus())) {
            throw new ConflictException("DOCUMENT_ACCEPTED", "An accepted document cannot be withdrawn");
        }
        documents.delete(d);
        audit.record("kyb.document.delete", d.getType() + " " + d.getFileName());
        return kyb.companyVerification(companyId);
    }

    private DocumentFile file(CompanyDocument d) {
        byte[] bytes = contents.load(d.getId()).orElseThrow(() -> new NotFoundException("DOCUMENT_CONTENT_MISSING",
                "The file of this document was not stored (uploaded before file storage); upload it again"));
        return new DocumentFile(d.getId(), d.getFileName(), d.getMime(), d.getSha256(), bytes);
    }

    private static NotFoundException notFound() {
        return new NotFoundException("DOCUMENT_NOT_FOUND", "Document not found");
    }

    /** Base name only, no control or path characters, ≤ 200 chars; empty → {@code document.<ext>}. */
    static String safeFileName(String raw, String mime) {
        String name = raw == null ? "" : raw;
        name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
        name = name.replaceAll("[\\p{Cntrl}\"<>:|?*]", "_").strip();
        if (name.isEmpty() || name.chars().allMatch(c -> c == '.')) {
            name = "document." + DocumentSignature.extension(mime);
        }
        return name.length() <= MAX_FILE_NAME ? name : name.substring(name.length() - MAX_FILE_NAME);
    }

    static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
