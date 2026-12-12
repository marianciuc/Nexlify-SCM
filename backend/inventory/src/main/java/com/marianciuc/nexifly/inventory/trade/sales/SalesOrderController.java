package com.marianciuc.nexifly.inventory.trade.sales;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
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

import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.web.PageResponse;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.common.Roles;
import com.marianciuc.nexifly.inventory.trade.sales.SalesOrderDtos.DeliveryInput;
import com.marianciuc.nexifly.inventory.trade.sales.SalesOrderDtos.SalesOrderInput;
import com.marianciuc.nexifly.inventory.trade.sales.SalesOrderDtos.SalesOrderSummary;
import com.marianciuc.nexifly.inventory.trade.sales.SalesOrderDtos.SalesOrderView;

/** Direct sales orders. Reads {@code TRADE_READ}, writes {@code SALES_WRITE}. */
@RestController
@RequestMapping("/api/v1/inventory/sales-orders")
public class SalesOrderController {

    private static final int MAX_PAGE_SIZE = 100;

    private final SalesOrderService service;
    private final SalesIssueService issueService;

    public SalesOrderController(SalesOrderService service, SalesIssueService issueService) {
        this.service = service;
        this.issueService = issueService;
    }

    @GetMapping
    @PreAuthorize(Roles.TRADE_READ)
    public PageResponse<SalesOrderSummary> list(@RequestParam(required = false) String status,
                                                @RequestParam(required = false) UUID counterpartyId,
                                                @RequestParam(required = false) LocalDate from,
                                                @RequestParam(required = false) LocalDate to,
                                                @RequestParam(required = false) String deliveryStatus,
                                                @RequestParam(defaultValue = "0") int page,
                                                @RequestParam(defaultValue = "20") int size) {
        Page<SalesOrderSummary> found = service.list(status, counterpartyId, from, to, deliveryStatus,
                PageRequest.of(Math.max(0, page), Math.min(MAX_PAGE_SIZE, Math.max(1, size))));
        return new PageResponse<>(found.getContent(), found.getNumber(), found.getSize(), found.getTotalElements(),
                found.getTotalPages());
    }

    @GetMapping("/{id}")
    @PreAuthorize(Roles.TRADE_READ)
    public SalesOrderView get(@PathVariable String id) {
        return service.get(id(id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Roles.SALES_WRITE)
    public SalesOrderView create(@RequestBody SalesOrderInput input) {
        return service.create(input);
    }

    @PutMapping("/{id}")
    @PreAuthorize(Roles.SALES_WRITE)
    public SalesOrderView update(@PathVariable String id, @RequestBody SalesOrderInput input) {
        return service.update(id(id), input);
    }

    /** Changes the delivery of the order (WS-6): a draft takes any; a confirmed one can be switched to pickup. */
    @PutMapping("/{id}/delivery")
    @PreAuthorize(Roles.SALES_WRITE)
    public SalesOrderView changeDelivery(@PathVariable String id, @RequestBody DeliveryInput input) {
        return service.changeDelivery(id(id), input);
    }

    @PostMapping("/{id}/confirm")
    @PreAuthorize(Roles.SALES_WRITE)
    public SalesOrderView confirm(@PathVariable String id) {
        return service.confirm(id(id));
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize(Roles.SALES_WRITE)
    public SalesOrderView cancel(@PathVariable String id) {
        return service.cancel(id(id));
    }

    @PostMapping("/{id}/close")
    @PreAuthorize(Roles.SALES_WRITE)
    public SalesOrderView close(@PathVariable String id) {
        return service.close(id(id));
    }

    /** "Wydaj": the DRAFT WZ of what the order still has to issue; posting it is an ordinary document post. */
    @PostMapping("/{id}/issue")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Roles.STOCK_DOC_WRITE)
    public IssueResult issue(@PathVariable String id) {
        return new IssueResult(issueService.issue(id(id)).toString());
    }

    /** The id of the WZ draft created by {@code issue}. */
    public record IssueResult(String documentId) {
    }

    /** A malformed id cannot exist: the same 404 as a foreign one. */
    private static UUID id(String raw) {
        try {
            return Ids.uuid(raw);
        } catch (NotFoundException e) {
            throw new NotFoundException(SalesOrderService.SALES_ORDER_NOT_FOUND, "Sales order not found");
        }
    }
}
