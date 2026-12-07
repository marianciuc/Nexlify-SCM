package com.marianciuc.nexifly.inventory.trade.purchase;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.data.domain.Page;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.web.PageResponse;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.common.Roles;
import com.marianciuc.nexifly.inventory.trade.purchase.PurchaseOrderDtos.PurchaseOrderInput;
import com.marianciuc.nexifly.inventory.trade.purchase.PurchaseOrderDtos.PurchaseOrderSummary;
import com.marianciuc.nexifly.inventory.trade.purchase.PurchaseOrderDtos.PurchaseOrderView;

/** Purchase orders. Reads {@code TRADE_READ}, writes {@code PURCHASE_WRITE}, the PDF {@code PURCHASE_PDF}. */
@RestController
@RequestMapping("/api/v1/inventory/purchase-orders")
public class PurchaseOrderController {

    private static final int MAX_PAGE_SIZE = 100;

    private final PurchaseOrderService service;
    private final PurchaseReceiveService receiveService;

    public PurchaseOrderController(PurchaseOrderService service, PurchaseReceiveService receiveService) {
        this.service = service;
        this.receiveService = receiveService;
    }

    @GetMapping
    @PreAuthorize(Roles.TRADE_READ)
    public PageResponse<PurchaseOrderSummary> list(@RequestParam(required = false) String status,
                                                   @RequestParam(required = false) UUID counterpartyId,
                                                   @RequestParam(required = false) LocalDate from,
                                                   @RequestParam(required = false) LocalDate to,
                                                   @RequestParam(defaultValue = "0") int page,
                                                   @RequestParam(defaultValue = "20") int size) {
        Page<PurchaseOrderSummary> found = service.list(status, counterpartyId, from, to,
                PageRequest.of(Math.max(0, page), Math.min(MAX_PAGE_SIZE, Math.max(1, size))));
        return new PageResponse<>(found.getContent(), found.getNumber(), found.getSize(), found.getTotalElements(),
                found.getTotalPages());
    }

    @GetMapping("/{id}")
    @PreAuthorize(Roles.TRADE_READ)
    public PurchaseOrderView get(@PathVariable String id) {
        return service.get(id(id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Roles.PURCHASE_WRITE)
    public PurchaseOrderView create(@RequestBody PurchaseOrderInput input) {
        return service.create(input);
    }

    @PutMapping("/{id}")
    @PreAuthorize(Roles.PURCHASE_WRITE)
    public PurchaseOrderView update(@PathVariable String id, @RequestBody PurchaseOrderInput input) {
        return service.update(id(id), input);
    }

    @PostMapping("/{id}/send")
    @PreAuthorize(Roles.PURCHASE_WRITE)
    public PurchaseOrderView send(@PathVariable String id) {
        return service.send(id(id));
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize(Roles.PURCHASE_WRITE)
    public PurchaseOrderView cancel(@PathVariable String id) {
        return service.cancel(id(id));
    }

    @PostMapping("/{id}/close")
    @PreAuthorize(Roles.PURCHASE_WRITE)
    public PurchaseOrderView close(@PathVariable String id) {
        return service.close(id(id));
    }

    /** "Przyjmij": the DRAFT PZ of what the order still has to receive; posting it is an ordinary document post. */
    @PostMapping("/{id}/receive")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Roles.STOCK_DOC_WRITE)
    public ReceiveResult receive(@PathVariable String id) {
        return new ReceiveResult(receiveService.receive(id(id)).toString());
    }

    /** The id of the PZ draft created by {@code receive}. */
    public record ReceiveResult(String documentId) {
    }

    @GetMapping(value = "/{id}/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    @PreAuthorize(Roles.PURCHASE_PDF)
    public ResponseEntity<byte[]> pdf(@PathVariable String id) {
        PurchaseOrderService.Pdf pdf = service.pdf(id(id));
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(pdf.fileName()).build().toString())
                .contentType(MediaType.APPLICATION_PDF)
                .body(pdf.content());
    }

    /** A malformed id cannot exist: the same 404 as a foreign one. */
    private static UUID id(String raw) {
        try {
            return Ids.uuid(raw);
        } catch (NotFoundException e) {
            throw new NotFoundException(PurchaseOrderService.PURCHASE_ORDER_NOT_FOUND, "Purchase order not found");
        }
    }
}
