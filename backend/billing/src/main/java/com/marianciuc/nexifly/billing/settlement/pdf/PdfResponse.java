package com.marianciuc.nexifly.billing.settlement.pdf;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** The HTTP answer of a settlement PDF: inline, no sniffing, never cached (a cancel or storno mark must show at once). */
public final class PdfResponse {

    private PdfResponse() {
    }

    public static ResponseEntity<byte[]> of(PdfFile file) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.inline().filename(file.fileName()).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_PDF)
                .body(file.content());
    }
}
