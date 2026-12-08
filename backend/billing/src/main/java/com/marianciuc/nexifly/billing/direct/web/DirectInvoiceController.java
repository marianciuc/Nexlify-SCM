package com.marianciuc.nexifly.billing.direct.web;

import java.util.UUID;

import com.marianciuc.nexifly.billing.direct.DirectCorrectionService;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.CorrectionInput;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.CorrectionProposal;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.DirectInvoiceSummary;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.DirectInvoiceView;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.IssueInput;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.OrderInvoicing;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.XmlDocument;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceRoles;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceService;
import com.marianciuc.nexifly.commons.web.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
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
 * Lives in {@code direct.web}, not {@code web}: {@code invoice} already depends on {@code web.dto}, so a
 * {@code web → direct → invoice} edge would close new package cycles in the frozen ArchUnit cycle rule.
 *
 * <p>Invoices a company issues to its own customers from a sales order (WS-3). {@code {id}} is the invoice UUID;
 * another company's invoice → 404 {@code NOT_FOUND}. {@code POST /direct-invoices} honours {@code Idempotency-Key}.
 */
@RestController
@RequestMapping("/api/v1/billing")
@RequiredArgsConstructor
public class DirectInvoiceController {

    private static final int MAX_PAGE_SIZE = 100;

    private final DirectInvoiceService service;
    private final DirectCorrectionService corrections;

    @PostMapping("/direct-invoices")
    @PreAuthorize(DirectInvoiceRoles.ISSUE)
    public ResponseEntity<DirectInvoiceView> issue(@RequestBody IssueInput input) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.issue(input));
    }

    /**
     * {@code paymentStatus}: NOT_APPLICABLE, UNPAID, PARTIALLY_PAID, PAID or TO_REFUND (anything else → 400);
     * {@code overdue=true}: VAT and settlement invoices with something open after their due day (Warsaw).
     */
    @GetMapping("/direct-invoices")
    @PreAuthorize(DirectInvoiceRoles.READ)
    public PageResponse<DirectInvoiceSummary> listDirectInvoices(@RequestParam(required = false) UUID salesOrderId,
                                                   @RequestParam(required = false) String kind,
                                                   @RequestParam(required = false) String ksefStatus,
                                                   @RequestParam(required = false) String q,
                                                   @RequestParam(required = false) String paymentStatus,
                                                   @RequestParam(required = false) Boolean overdue,
                                                   @RequestParam(defaultValue = "0") int page,
                                                   @RequestParam(defaultValue = "20") int size) {
        return service.list(salesOrderId, kind, ksefStatus, q, paymentStatus, overdue,
                PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, MAX_PAGE_SIZE)));
    }

    @GetMapping("/direct-invoices/{id}")
    @PreAuthorize(DirectInvoiceRoles.READ)
    public DirectInvoiceView getDirectInvoice(@PathVariable UUID id) {
        return service.get(id);
    }

    @PostMapping("/direct-invoices/{id}/cancel")
    @PreAuthorize(DirectInvoiceRoles.ISSUE)
    public DirectInvoiceView cancel(@PathVariable UUID id) {
        return service.cancel(id);
    }

    /** A line-level correction (FK) of a VAT, settlement or advance invoice; 201 with the correction. */
    @PostMapping("/direct-invoices/{id}/corrections")
    @PreAuthorize(DirectInvoiceRoles.ISSUE)
    public ResponseEntity<DirectInvoiceView> correct(@PathVariable UUID id, @RequestBody CorrectionInput input) {
        return ResponseEntity.status(HttpStatus.CREATED).body(corrections.correct(id, input));
    }

    /** Which quantities of this invoice to correct after a WZ storno; inventory down → 503. */
    @GetMapping("/direct-invoices/{id}/correction-proposal")
    @PreAuthorize(DirectInvoiceRoles.ISSUE)
    public CorrectionProposal correctionProposal(@PathVariable UUID id) {
        return corrections.proposal(id);
    }

    /**
     * The invoice's FA(3) XML as stored at issue (the bytes KSeF receives), issuer only: another company's invoice →
     * 404; a pro forma → 404 {@code INVOICE_XML_NOT_AVAILABLE}. Downloaded as {@code {number with _}.xml}.
     */
    @GetMapping("/invoices/{id}/xml")
    @PreAuthorize(DirectInvoiceRoles.READ)
    public ResponseEntity<byte[]> xml(@PathVariable UUID id) {
        XmlDocument doc = service.xml(id);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(doc.fileName()).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.APPLICATION_XML)
                .body(doc.content());
    }

    /**
     * Sends an invoice KSeF rejected again (the stored XML, the same number): 409 {@code KSEF_RETRY_NOT_ALLOWED}
     * unless {@code ksefStatus = REJECTED} and not cancelled; {@code mode=off} → 409 {@code KSEF_DISABLED}.
     */
    @PostMapping("/direct-invoices/{id}/ksef/retry")
    @PreAuthorize(DirectInvoiceRoles.ISSUE)
    public DirectInvoiceView retryKsef(@PathVariable UUID id) {
        return service.retryKsef(id);
    }

    /**
     * The UPO (Urzędowe Poświadczenie Odbioru) KSeF issued for the invoice, as KSeF sent it, issuer only: another
     * company's invoice → 404; no UPO (not sent, not accepted yet, or none stored) → 404 {@code INVOICE_UPO_NOT_AVAILABLE}.
     */
    @GetMapping("/invoices/{id}/upo")
    @PreAuthorize(DirectInvoiceRoles.READ)
    public ResponseEntity<byte[]> upo(@PathVariable UUID id) {
        XmlDocument doc = service.upo(id);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(doc.fileName()).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.APPLICATION_XML)
                .body(doc.content());
    }

    @GetMapping("/sales-orders/{salesOrderId}/invoicing")
    @PreAuthorize(DirectInvoiceRoles.READ)
    public OrderInvoicing invoicing(@PathVariable UUID salesOrderId) {
        return service.orderInvoicing(salesOrderId);
    }
}
