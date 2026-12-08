package com.marianciuc.nexifly.billing.settlement.web;

import java.time.LocalDate;
import java.util.UUID;

import com.marianciuc.nexifly.billing.settlement.PaymentJournalService;
import com.marianciuc.nexifly.billing.settlement.PaymentJournalService.CsvFile;
import com.marianciuc.nexifly.billing.settlement.PaymentJournalService.JournalFilter;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.PaymentInput;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.PaymentView;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.ReasonInput;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.StornoInput;
import com.marianciuc.nexifly.billing.settlement.SettlementRoles;
import com.marianciuc.nexifly.billing.settlement.pdf.PdfResponse;
import com.marianciuc.nexifly.billing.settlement.pdf.SettlementPdfService;
import com.marianciuc.nexifly.billing.settlement.cash.CashStorno;
import com.marianciuc.nexifly.commons.error.BadRequestException;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The payment journal (spec §7.2): KP/KW, bank, card and other payments. Another company's entry or register → 404
 * {@code NOT_FOUND}. {@code POST /payment-journal} honours {@code Idempotency-Key}.
 */
@RestController
@RequestMapping("/api/v1/billing/payment-journal")
@RequiredArgsConstructor
public class PaymentJournalController {

    private static final int MAX_PAGE_SIZE = 100;
    private static final MediaType CSV = MediaType.parseMediaType("text/csv; charset=UTF-8");

    private final PaymentJournalService service;
    private final CashStorno storno;
    private final SettlementPdfService pdfs;

    /** A page of summaries ({@code format=json}, size clamped 1…100) or the whole filtered list as CSV (≤ 10 000 rows). */
    @GetMapping
    @PreAuthorize(SettlementRoles.READ)
    public ResponseEntity<?> listPayments(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String direction,
            @RequestParam(required = false) String method,
            @RequestParam(required = false) UUID registerId,
            @RequestParam(required = false) UUID counterpartyId,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "false") boolean unallocatedOnly,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "json") String format) {
        JournalFilter filter = new JournalFilter(from, to, direction, method, registerId, counterpartyId, status,
                unallocatedOnly, q);
        if ("json".equalsIgnoreCase(format)) {
            return ResponseEntity.ok(service.list(filter,
                    PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, MAX_PAGE_SIZE))));
        }
        if (!"csv".equalsIgnoreCase(format)) {
            throw new BadRequestException("format must be json or csv");
        }
        CsvFile file = service.csv(filter);
        ResponseEntity.BodyBuilder ok = ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(file.fileName()).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(CSV);
        if (file.truncated()) {
            ok.header("X-Export-Truncated", "true");
        }
        return ok.body(file.content());
    }

    @PostMapping
    @PreAuthorize(SettlementRoles.OPERATE)
    public ResponseEntity<PaymentView> registerPayment(@RequestBody PaymentInput input) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.register(input));
    }

    @GetMapping("/{id}")
    @PreAuthorize(SettlementRoles.READ)
    public PaymentView getPayment(@PathVariable UUID id) {
        return service.get(id);
    }

    /** KP/KW as PDF (two copies); a payment that is not a cash document → 404 {@code PAYMENT_PDF_NOT_AVAILABLE}. */
    @GetMapping("/{id}/pdf")
    @PreAuthorize(SettlementRoles.READ)
    public ResponseEntity<byte[]> getPaymentPdf(@PathVariable UUID id) {
        return PdfResponse.of(pdfs.cashDocument(id));
    }

    /**
     * Reason required (400); cash documents only in the open period and only without a posted storno (409
     * {@code CASH_CANCEL_NOT_ALLOWED}); a storno itself only by MANAGE (403).
     */
    @PostMapping("/{id}/cancel")
    @PreAuthorize(SettlementRoles.OPERATE)
    public PaymentView cancelPayment(@PathVariable UUID id, @RequestBody(required = false) ReasonInput input) {
        return service.cancel(id, input);
    }

    /**
     * Black storno of a cash document of a closed period; 201 with the new document. Reason and date required (400);
     * open period, second storno, storno of a storno, not cash → 409 {@code CASH_STORNO_NOT_ALLOWED}.
     */
    @PostMapping("/{id}/storno")
    @PreAuthorize(SettlementRoles.MANAGE)
    public ResponseEntity<PaymentView> stornoPayment(@PathVariable UUID id,
                                                     @RequestBody(required = false) StornoInput input) {
        return ResponseEntity.status(HttpStatus.CREATED).body(storno.storno(id, input));
    }
}
