package com.marianciuc.nexifly.users.kyb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.users.domain.Repositories.CompanyDocumentRepository;
import com.marianciuc.nexifly.users.domain.Repositories.CompanyRepository;
import com.marianciuc.nexifly.users.domain.Repositories.VerificationCaseRepository;
import com.marianciuc.nexifly.users.support.AuditLog;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** T-KYB-05 (unit part): signature detection, file-name hygiene, digest and the upload guards before any I/O. */
class KybDocumentRulesTest {

    private final CompanyDocumentRepository documents = mock(CompanyDocumentRepository.class);
    private final CompanyDocumentContentStore contents = mock(CompanyDocumentContentStore.class);
    private final KybDocumentService service = new KybDocumentService(mock(CompanyRepository.class),
            mock(VerificationCaseRepository.class), documents, contents, mock(KybService.class), mock(AuditLog.class),
            Clock.systemUTC());

    @Test
    void signatureDecidesTheType() {
        assertThat(DocumentSignature.detect("%PDF-1.4 ...".getBytes())).contains(DocumentSignature.PDF);
        assertThat(DocumentSignature.detect(new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0}))
                .contains(DocumentSignature.JPEG);
        assertThat(DocumentSignature.detect(new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0}))
                .contains(DocumentSignature.PNG);
        assertThat(DocumentSignature.detect(new byte[]{'M', 'Z', (byte) 0x90, 0})).isEmpty();
        assertThat(DocumentSignature.detect(new byte[]{'%', 'P'})).isEmpty();
        assertThat(DocumentSignature.detect(null)).isEmpty();
        assertThat(DocumentSignature.extension(DocumentSignature.PNG)).isEqualTo("png");
        assertThat(DocumentSignature.extension(DocumentSignature.JPEG)).isEqualTo("jpg");
        assertThat(DocumentSignature.extension(DocumentSignature.PDF)).isEqualTo("pdf");
        assertThat(DocumentSignature.extension(null)).isEqualTo("bin");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "../../etc/passwd.pdf|passwd.pdf",
            "C:\\scans\\krs.pdf|krs.pdf",
            "a\"b<c>.pdf|a_b_c_.pdf",
            "  ..  |document.pdf",
            "''|document.pdf"})
    void fileNamesAreSanitized(String raw, String expected) {
        assertThat(KybDocumentService.safeFileName(raw, DocumentSignature.PDF)).isEqualTo(expected);
    }

    @Test
    void longFileNamesKeepTheirExtension() {
        String name = KybDocumentService.safeFileName("x".repeat(300) + ".pdf", DocumentSignature.PDF);
        assertThat(name).hasSize(KybDocumentService.MAX_FILE_NAME).endsWith(".pdf");
        assertThat(KybDocumentService.safeFileName(null, DocumentSignature.PNG)).isEqualTo("document.png");
    }

    @Test
    void sha256IsLowerHex() {
        assertThat(KybDocumentService.sha256("abc".getBytes()))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    void uploadGuardsRunBeforeAnyStorage() {
        UUID company = UUID.randomUUID();
        assertThatThrownBy(() -> service.upload(company, "SELFIE", "a.pdf", "%PDF-".getBytes()))
                .isInstanceOfSatisfying(DomainException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("DOCUMENT_TYPE_NOT_ALLOWED");
                    assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
                });
        assertThatThrownBy(() -> service.upload(company, null, "a.pdf", "%PDF-".getBytes()))
                .isInstanceOfSatisfying(DomainException.class,
                        e -> assertThat(e.getCode()).isEqualTo("DOCUMENT_TYPE_NOT_ALLOWED"));
        assertThatThrownBy(() -> service.upload(company, "KRS_EXTRACT", "a.pdf", new byte[0]))
                .isInstanceOfSatisfying(DomainException.class,
                        e -> assertThat(e.getCode()).isEqualTo("DOCUMENT_FILE_REQUIRED"));
        assertThatThrownBy(() -> service.upload(company, "KRS_EXTRACT", "a.pdf",
                new byte[(int) KybDocumentService.MAX_BYTES + 1]))
                .isInstanceOfSatisfying(DomainException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("DOCUMENT_TOO_LARGE");
                    assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.CONTENT_TOO_LARGE);
                });
        assertThatThrownBy(() -> service.upload(company, "KRS_EXTRACT", "renamed.pdf", new byte[]{'M', 'Z', 0, 0}))
                .isInstanceOfSatisfying(DomainException.class,
                        e -> assertThat(e.getCode()).isEqualTo("DOCUMENT_TYPE_NOT_ALLOWED"));
        verifyNoInteractions(documents, contents);
    }
}
