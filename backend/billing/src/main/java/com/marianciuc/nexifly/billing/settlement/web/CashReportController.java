package com.marianciuc.nexifly.billing.settlement.web;

import java.util.UUID;

import com.marianciuc.nexifly.billing.settlement.SettlementDtos.CashReportView;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.ReasonInput;
import com.marianciuc.nexifly.billing.settlement.SettlementRoles;
import com.marianciuc.nexifly.billing.settlement.pdf.PdfResponse;
import com.marianciuc.nexifly.billing.settlement.pdf.SettlementPdfService;
import com.marianciuc.nexifly.billing.settlement.cash.CashReportService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Cash reports by id (spec §7.1); the list and the close live under the register ({@link CashRegisterController}).
 * Another company's report → 404 {@code NOT_FOUND}.
 */
@RestController
@RequestMapping("/api/v1/billing/cash-reports")
@RequiredArgsConstructor
public class CashReportController {

    private final CashReportService service;
    private final SettlementPdfService pdfs;

    /** The report with its lines. */
    @GetMapping("/{id}")
    @PreAuthorize(SettlementRoles.READ)
    public CashReportView getCashReport(@PathVariable UUID id) {
        return service.get(id);
    }

    /** RK as PDF; a reopened report is printed as a draft (banner, totals from its lines). */
    @GetMapping("/{id}/pdf")
    @PreAuthorize(SettlementRoles.READ)
    public ResponseEntity<byte[]> getCashReportPdf(@PathVariable UUID id) {
        return PdfResponse.of(pdfs.cashReport(id));
    }

    /** Only the register's latest closed report (409 {@code CASH_REPORT_NOT_LATEST}); reason required (400). */
    @PostMapping("/{id}/reopen")
    @PreAuthorize(SettlementRoles.REOPEN)
    public CashReportView reopenCashReport(@PathVariable UUID id, @RequestBody(required = false) ReasonInput input) {
        return service.reopen(id, input);
    }
}
