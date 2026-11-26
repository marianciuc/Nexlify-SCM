package com.marianciuc.nexifly.billing.web;

import java.util.List;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.finance.SellerFinanceService;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.invoice.InvoiceViews;
import com.marianciuc.nexifly.billing.payment.Payment;
import com.marianciuc.nexifly.billing.payment.PaymentService;
import com.marianciuc.nexifly.billing.web.dto.FinanceDtos;
import com.marianciuc.nexifly.billing.web.dto.InvoiceDtos;
import com.marianciuc.nexifly.billing.web.dto.PaymentDtos;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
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
 * Invoices (SCR-109/110) and seller finance (SCR-226). {@code {invoiceId}} is the invoice number (URL-encoded,
 * e.g. {@code FV%2F2026%2F11%2F00127}) or its UUID.
 */
@RestController
@RequestMapping("/api/v1/billing")
@RequiredArgsConstructor
public class InvoiceController {

    private final InvoiceViews views;
    private final PaymentService payments;
    private final SellerFinanceService sellerFinance;
    private final InvoiceRepository invoices;

    /** {@code BuyerInvoice[]}; {@code role=buyer} (default) or {@code seller}. {@code view} is accepted and ignored. */
    @GetMapping("/invoices")
    public List<InvoiceDtos.BuyerInvoice> list(@RequestParam(required = false) String role,
                                               @RequestParam(required = false) String view) {
        return views.list(role);
    }

    @GetMapping("/invoices/{invoiceId}")
    public InvoiceDtos.BuyerInvoice get(@PathVariable String invoiceId) {
        return views.get(invoiceId);
    }

    @GetMapping(value = "/invoices/{invoiceId}/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> pdf(@PathVariable String invoiceId) {
        InvoiceViews.Pdf pdf = views.pdf(invoiceId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(pdf.fileName()).build().toString())
                .contentType(MediaType.APPLICATION_PDF)
                .body(pdf.content());
    }

    /** DLG-214: bank transfer registered by the receiving side → {@code SellerPayment}. */
    @PostMapping("/invoices/{invoiceId}/payments")
    @PreAuthorize("hasAnyRole('SALES_MANAGER','COMPANY_FINANCE','COMPANY_ADMIN','FINANCE_OFFICER','PLATFORM_MODERATOR','PLATFORM_ADMIN')")
    public ResponseEntity<PaymentDtos.SellerPayment> registerTransfer(@PathVariable String invoiceId,
                                                                      @Valid @RequestBody PaymentDtos.RegisterTransferInput input) {
        Payment p = payments.registerTransfer(invoiceId, Amounts.parse(input.amount(), "amount"), input.bookedAt(),
                input.reference());
        Invoice inv = invoices.findById(p.getInvoiceId()).orElseThrow();
        return ResponseEntity.status(HttpStatus.CREATED).body(SellerFinanceService.sellerPaymentOf(p, inv));
    }

    @GetMapping("/seller/finance")
    @PreAuthorize("hasAnyRole('SALES_MANAGER','COMPANY_FINANCE','COMPANY_ADMIN')")
    public FinanceDtos.SellerFinance sellerFinance() {
        return sellerFinance.finance();
    }
}
