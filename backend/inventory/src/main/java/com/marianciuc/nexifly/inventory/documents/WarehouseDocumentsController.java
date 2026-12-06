package com.marianciuc.nexifly.inventory.documents;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.marianciuc.nexifly.inventory.common.Roles;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.BatchRecallView;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.BatchView;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.BlockBatchInput;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.CancelInput;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.RecallBatchInput;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.RecountInput;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.SaveCountsInput;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.AddStocktakeLineInput;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.StartStocktakeInput;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.StockDocInput;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.StockDocumentDetailView;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.StockDocumentView;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.StocktakeView;

/**
 * Warehouse accounting endpoints of frontend-api-map §3.4: batches (SCR-303/304, DLG-303), stock documents
 * (SCR-306…310) and stocktakes (SCR-311/312, DLG-308/309). Ownership = caller's company (foreign → 404); per-type
 * document roles (PZK/RW/PW/storno → supervisor) are checked in the services.
 */
@RestController
@RequestMapping("/api/v1/inventory")
public class WarehouseDocumentsController {

    private static final String DOC_ANY = Roles.STOCK_DOC_WRITE + " or " + Roles.STOCK_DOC_APPROVE;

    private final BatchService batches;
    private final BatchRecallService recalls;
    private final StockDocumentService documents;
    private final StocktakeService stocktakes;

    public WarehouseDocumentsController(BatchService batches, BatchRecallService recalls,
                                        StockDocumentService documents, StocktakeService stocktakes) {
        this.batches = batches;
        this.recalls = recalls;
        this.documents = documents;
        this.stocktakes = stocktakes;
    }

    // ------------------------------------------------------------------ batches

    @GetMapping("/batches")
    @PreAuthorize(Roles.STOCK_READ)
    public List<BatchView> batches(@RequestParam(name = "warehouse", required = false) String warehouse) {
        return batches.list(warehouse);
    }

    @GetMapping("/batches/{batchId}")
    @PreAuthorize(Roles.STOCK_READ)
    public BatchView batch(@PathVariable String batchId) {
        return batches.get(batchId);
    }

    @PostMapping("/batches/{batchId}/block")
    @PreAuthorize(DOC_ANY)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void block(@PathVariable String batchId, @RequestBody BlockBatchInput body) {
        batches.block(batchId, body);
    }

    /** BL-50 (DLG-304): recall the batch and its MM descendants, notify the buyers of its forward trace. */
    @PostMapping("/batches/{batchId}/recall")
    @PreAuthorize(Roles.BATCH_RECALL)
    public BatchRecallView recall(@PathVariable String batchId, @RequestBody(required = false) RecallBatchInput body) {
        return recalls.recall(batchId, body);
    }

    // ------------------------------------------------------------------ documents

    @GetMapping("/documents")
    @PreAuthorize(Roles.STOCK_READ)
    public List<StockDocumentView> documents() {
        return documents.list();
    }

    @GetMapping("/documents/{docId}")
    @PreAuthorize(Roles.STOCK_READ)
    public StockDocumentDetailView document(@PathVariable String docId) {
        return documents.get(docId);
    }

    @PutMapping("/documents/drafts")
    @PreAuthorize(DOC_ANY)
    public StockDocumentView saveDraft(@RequestBody StockDocInput body) {
        return documents.saveDraft(body);
    }

    @PostMapping("/documents")
    @PreAuthorize(DOC_ANY)
    public StockDocumentView post(@RequestBody StockDocInput body) {
        return documents.post(body);
    }

    @PostMapping("/documents/{docId}/cancel")
    @PreAuthorize(DOC_ANY)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable String docId, @RequestBody(required = false) CancelInput body) {
        documents.cancel(docId, body == null ? null : body.reason());
    }

    // ------------------------------------------------------------------ stocktakes

    @GetMapping("/stocktakes")
    @PreAuthorize(Roles.STOCK_READ)
    public List<StocktakeView> stocktakes() {
        return stocktakes.list();
    }

    @GetMapping("/stocktakes/{id}")
    @PreAuthorize(Roles.STOCK_READ)
    public StocktakeView stocktake(@PathVariable String id) {
        return stocktakes.get(id);
    }

    @PostMapping("/stocktakes")
    @PreAuthorize(Roles.STOCK_DOC_WRITE)
    public StocktakeView start(@RequestBody StartStocktakeInput body) {
        return stocktakes.start(body);
    }

    @PutMapping("/stocktakes/{id}/counts")
    @PreAuthorize(Roles.STOCK_DOC_WRITE)
    public StocktakeView counts(@PathVariable String id, @RequestBody SaveCountsInput body) {
        return stocktakes.saveCounts(id, body == null ? null : body.counts());
    }

    @PostMapping("/stocktakes/{id}/recount")
    @PreAuthorize(Roles.STOCK_DOC_WRITE)
    public StocktakeView recount(@PathVariable String id, @RequestBody(required = false) RecountInput body) {
        return stocktakes.recount(id, body == null ? null : body.lineId());
    }

    /** A product found where the sheet has no line for it. */
    @PostMapping("/stocktakes/{id}/lines")
    @PreAuthorize(Roles.STOCK_DOC_WRITE)
    public StocktakeView addLine(@PathVariable String id, @RequestBody AddStocktakeLineInput body) {
        return stocktakes.addLine(id, body);
    }

    @PostMapping("/stocktakes/{id}/lines/{lineId}/move-reservation")
    @PreAuthorize(Roles.STOCK_DOC_WRITE)
    public StocktakeView moveReservation(@PathVariable String id, @PathVariable String lineId) {
        return stocktakes.moveReservation(id, lineId);
    }

    @PostMapping("/stocktakes/{id}/post")
    @PreAuthorize(Roles.STOCK_DOC_APPROVE)
    public StocktakeView post(@PathVariable String id) {
        return stocktakes.post(id);
    }
}
