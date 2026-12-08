package com.marianciuc.nexifly.billing.settlement.web;

import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.settlement.SettlementDtos.CashRegisterInput;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.CashRegisterView;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.CashReportView;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.CloseReportInput;
import com.marianciuc.nexifly.billing.settlement.SettlementRoles;
import com.marianciuc.nexifly.billing.settlement.cash.CashRegisterService;
import com.marianciuc.nexifly.billing.settlement.cash.CashReportService;
import com.marianciuc.nexifly.commons.web.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Cash registers of the caller's company (spec §7.1). Another company's register → 404 {@code NOT_FOUND}.
 * {@code POST} honours {@code Idempotency-Key}.
 */
@RestController
@RequestMapping("/api/v1/billing/cash-registers")
@RequiredArgsConstructor
public class CashRegisterController {

    private static final int MAX_PAGE_SIZE = 100;

    private final CashRegisterService service;
    private final CashReportService reports;

    @GetMapping
    @PreAuthorize(SettlementRoles.READ)
    public List<CashRegisterView> listCashRegisters(@RequestParam(required = false) String status) {
        return service.list(status);
    }

    @PostMapping
    @PreAuthorize(SettlementRoles.MANAGE)
    public ResponseEntity<CashRegisterView> createCashRegister(@RequestBody CashRegisterInput input) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(input));
    }

    @GetMapping("/{id}")
    @PreAuthorize(SettlementRoles.READ)
    public CashRegisterView getCashRegister(@PathVariable UUID id) {
        return service.get(id);
    }

    /** The code must stay the same (409 {@code CASH_REGISTER_CODE_IMMUTABLE}); opening date/balance only without documents. */
    @PutMapping("/{id}")
    @PreAuthorize(SettlementRoles.MANAGE)
    public CashRegisterView updateCashRegister(@PathVariable UUID id, @RequestBody CashRegisterInput input) {
        return service.update(id, input);
    }

    @PostMapping("/{id}/archive")
    @PreAuthorize(SettlementRoles.MANAGE)
    public CashRegisterView archiveCashRegister(@PathVariable UUID id) {
        return service.archive(id);
    }

    /** The register's cash reports, newest first, without lines (size clamped 1…100). */
    @GetMapping("/{id}/reports")
    @PreAuthorize(SettlementRoles.READ)
    public PageResponse<CashReportView> listCashReports(@PathVariable UUID id,
                                                        @RequestParam(defaultValue = "0") int page,
                                                        @RequestParam(defaultValue = "20") int size) {
        return reports.list(id, PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, MAX_PAGE_SIZE)));
    }

    /**
     * Closes the open period through {@code periodTo} (422 {@code CASH_REPORT_PERIOD_INVALID} outside
     * {@code [openFrom, today]}); 201 with the report and its lines. A reopened report is closed again in place.
     */
    @PostMapping("/{id}/reports")
    @PreAuthorize(SettlementRoles.MANAGE)
    public ResponseEntity<CashReportView> closeCashReport(@PathVariable UUID id,
                                                          @RequestBody(required = false) CloseReportInput input) {
        return ResponseEntity.status(HttpStatus.CREATED).body(reports.close(id, input));
    }
}
