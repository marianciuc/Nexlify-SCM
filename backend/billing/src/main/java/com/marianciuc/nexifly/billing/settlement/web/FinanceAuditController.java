package com.marianciuc.nexifly.billing.settlement.web;

import java.time.LocalDate;
import java.util.UUID;

import com.marianciuc.nexifly.billing.settlement.FinanceAuditService;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.AuditEntryView;
import com.marianciuc.nexifly.billing.settlement.SettlementRoles;
import com.marianciuc.nexifly.commons.web.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The finance action log (spec §7.3): owner and finance only; the log is append-only, there is nothing to change. */
@RestController
@RequestMapping("/api/v1/billing/finance-audit")
@RequiredArgsConstructor
public class FinanceAuditController {

    private static final int MAX_PAGE_SIZE = 100;

    private final FinanceAuditService service;

    @GetMapping
    @PreAuthorize(SettlementRoles.AUDIT)
    public PageResponse<AuditEntryView> list(
            @RequestParam(required = false) UUID entityId,
            @RequestParam(required = false) String entityType,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return service.list(entityId, entityType, from, to,
                PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, MAX_PAGE_SIZE)));
    }
}
