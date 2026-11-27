package com.marianciuc.nexifly.inventory.documents;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.marianciuc.nexifly.inventory.common.Roles;
import com.marianciuc.nexifly.inventory.documents.LedgerDtos.BatchTrace;
import com.marianciuc.nexifly.inventory.documents.LedgerDtos.OrderTrace;
import com.marianciuc.nexifly.inventory.documents.LedgerDtos.StockValuation;

/**
 * Vault note 34 §9 read side of the warehouse ledger: stock valuation at a date, batch traceability
 * (FORWARD / BACKWARD), order backward trace and the PDF of a warehouse document. Ownership = caller's company
 * (foreign → 404); 💰 fields follow {@code CostFieldsAdvice} / {@code CostVisibility}.
 */
@RestController
@RequestMapping("/api/v1/inventory")
public class StockLedgerController {

    private final ValuationService valuation;
    private final TraceService trace;
    private final DocumentPdfService pdfs;

    public StockLedgerController(ValuationService valuation, TraceService trace, DocumentPdfService pdfs) {
        this.valuation = valuation;
        this.trace = trace;
        this.pdfs = pdfs;
    }

    /** {@code warehouseId} = warehouse UUID or code; {@code at} = YYYY-MM-DD (end of day) or ISO instant. */
    @GetMapping("/valuation")
    @PreAuthorize(Roles.STOCK_VALUATION)
    public StockValuation valuation(@RequestParam(required = false) String warehouseId,
                                    @RequestParam(required = false) String at,
                                    @RequestParam(required = false) String offerId) {
        return valuation.valuation(warehouseId, at, offerId);
    }

    @GetMapping("/batches/{batchId}/trace")
    @PreAuthorize(Roles.STOCK_TRACE)
    public BatchTrace batchTrace(@PathVariable String batchId,
                                 @RequestParam(required = false, defaultValue = "FORWARD") String direction) {
        return trace.batchTrace(batchId, direction);
    }

    @GetMapping("/trace/orders/{orderId}")
    @PreAuthorize(Roles.STOCK_TRACE)
    public OrderTrace orderTrace(@PathVariable String orderId) {
        return trace.orderTrace(orderId);
    }

    @GetMapping(value = "/documents/{docId}/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    @PreAuthorize(Roles.STOCK_DOC_PDF)
    public ResponseEntity<byte[]> pdf(@PathVariable String docId) {
        DocumentPdfService.Pdf pdf = pdfs.pdf(docId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(pdf.fileName()).build().toString())
                .contentType(MediaType.APPLICATION_PDF)
                .body(pdf.content());
    }
}
