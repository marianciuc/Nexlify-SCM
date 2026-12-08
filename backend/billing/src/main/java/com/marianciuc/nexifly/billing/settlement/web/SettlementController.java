package com.marianciuc.nexifly.billing.settlement.web;

import java.util.UUID;

import com.marianciuc.nexifly.billing.settlement.PaymentJournalService.CsvFile;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.AgingView;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.CounterpartyBalanceRow;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.CounterpartySettlementView;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.ExceptionRow;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.OpenItemView;
import com.marianciuc.nexifly.billing.settlement.SettlementRoles;
import com.marianciuc.nexifly.billing.settlement.pdf.PdfResponse;
import com.marianciuc.nexifly.billing.settlement.report.DunningService;
import com.marianciuc.nexifly.billing.settlement.report.SettlementReportService;
import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.web.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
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

/**
 * Rozrachunki (spec §7.3): balances, one counterparty, open items, aging, exceptions. Read-only. A counterparty without
 * an item or payment in the caller's company is 404 {@code NOT_FOUND}; an unknown {@code side}, {@code bucket} or
 * {@code format} is 400. {@code size} is clamped to 1…100; {@code format=csv} exports up to the configured row limit
 * ({@code X-Export-Truncated: true} when cut).
 */
@RestController
@RequestMapping("/api/v1/billing/settlements")
@RequiredArgsConstructor
public class SettlementController {

    private static final MediaType CSV = MediaType.parseMediaType("text/csv; charset=UTF-8");

    private final SettlementReportService service;
    private final DunningService dunning;

    @GetMapping("/counterparties")
    @PreAuthorize(SettlementRoles.READ)
    public ResponseEntity<?> counterparties(
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "false") boolean overdueOnly,
            @RequestParam(defaultValue = "ALL") String side,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "json") String format) {
        if (csv(format)) {
            return file(service.balancesCsv(q, overdueOnly, side));
        }
        PageResponse<CounterpartyBalanceRow> rows = service.balances(q, overdueOnly, side, pageable(page, size));
        return ResponseEntity.ok(rows);
    }

    @GetMapping("/counterparties/{counterpartyId}")
    @PreAuthorize(SettlementRoles.READ)
    public CounterpartySettlementView counterparty(@PathVariable UUID counterpartyId) {
        return service.counterparty(counterpartyId);
    }

    /**
     * Wezwanie do zapłaty as PDF: the counterparty's overdue direct sales invoices as of today. {@code deadlineDays}
     * 1…30 (else 400); nothing overdue → 409 {@code SETTLEMENT_NOTHING_OVERDUE}; written to the finance audit log.
     */
    @GetMapping("/counterparties/{counterpartyId}/dunning-letter")
    @PreAuthorize(SettlementRoles.OPERATE)
    public ResponseEntity<byte[]> dunningLetter(@PathVariable UUID counterpartyId,
                                                @RequestParam(defaultValue = "7") int deadlineDays) {
        return PdfResponse.of(dunning.letter(counterpartyId, deadlineDays));
    }

    @GetMapping("/open-items")
    @PreAuthorize(SettlementRoles.READ)
    public ResponseEntity<?> openItems(
            @RequestParam(defaultValue = "ALL") String side,
            @RequestParam(required = false) UUID counterpartyId,
            @RequestParam(defaultValue = "false") boolean overdueOnly,
            @RequestParam(required = false) String bucket,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "json") String format) {
        if (csv(format)) {
            return file(service.openItemsCsv(side, counterpartyId, overdueOnly, bucket));
        }
        PageResponse<OpenItemView> rows = service.openItems(side, counterpartyId, overdueOnly, bucket,
                pageable(page, size));
        return ResponseEntity.ok(rows);
    }

    @GetMapping("/aging")
    @PreAuthorize(SettlementRoles.READ)
    public ResponseEntity<?> aging(@RequestParam(defaultValue = "RECEIVABLE") String side,
                                   @RequestParam(defaultValue = "json") String format) {
        if (csv(format)) {
            return file(service.agingCsv(side));
        }
        AgingView view = service.aging(side);
        return ResponseEntity.ok(view);
    }

    @GetMapping("/exceptions")
    @PreAuthorize(SettlementRoles.READ)
    public PageResponse<ExceptionRow> exceptions(@RequestParam(defaultValue = "0") int page,
                                                 @RequestParam(defaultValue = "20") int size) {
        return service.exceptions(pageable(page, size));
    }

    private static Pageable pageable(int page, int size) {
        return PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, SettlementReportService.MAX_PAGE_SIZE));
    }

    private static boolean csv(String format) {
        if ("json".equalsIgnoreCase(format)) {
            return false;
        }
        if (!"csv".equalsIgnoreCase(format)) {
            throw new BadRequestException("format must be json or csv");
        }
        return true;
    }

    private static ResponseEntity<byte[]> file(CsvFile file) {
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
}
