package com.marianciuc.nexifly.billing.financing.web;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.BillingErrors;
import com.marianciuc.nexifly.billing.financing.FinancingProperties;
import com.marianciuc.nexifly.billing.financing.FinancingService;
import com.marianciuc.nexifly.billing.financing.FinancingViews;
import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.DomainException;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Deferred payments over the SIMULATED financing partner (WS-8). Everything is scoped to the JWT company. */
@RestController
@RequestMapping("/api/v1/billing/financing")
@RequiredArgsConstructor
public class FinancingController {

    private static final String BUYER = "hasAnyRole('PURCHASER','COMPANY_ADMIN','COMPANY_FINANCE')";

    private final FinancingService service;
    private final FinancingProperties props;

    @GetMapping("/offer")
    @PreAuthorize(BUYER)
    public FinancingViews.Offer offer(@RequestParam String orderId) {
        return service.offer(orderId);
    }

    @PostMapping("/agreements")
    @PreAuthorize(BUYER)
    public ResponseEntity<FinancingViews.AgreementView> create(@Valid @RequestBody FinancingViews.CreateAgreement body,
                                                               @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(body.orderId(), Integer.parseInt(body.termDays()), key));
    }

    /** {@code role=buyer} (default) or {@code seller}; the caller's own agreements only. */
    @GetMapping("/agreements")
    @PreAuthorize("isAuthenticated()")
    public List<FinancingViews.AgreementView> list(@RequestParam(required = false) String role) {
        return service.list(role);
    }

    @PostMapping("/agreements/{id}/repay")
    @PreAuthorize(BUYER)
    public FinancingViews.AgreementView repay(@PathVariable UUID id) {
        return service.repay(id);
    }

    /** Fake gateway only: reports the repayment of the stand's payment; 404 with a real provider. */
    @PostMapping("/agreements/{id}/repay/simulate")
    @PreAuthorize(BUYER)
    public FinancingViews.AgreementView simulateRepayment(@PathVariable UUID id) {
        return service.simulateRepayment(id);
    }

    /** Test hook (profile local, {@code billing.financing.test-hooks=true}): runs the overdue job as of a given instant. */
    @PostMapping("/jobs/overdue")
    @PreAuthorize("hasAnyRole('PLATFORM_ADMIN','FINANCE_OFFICER')")
    public Map<String, Object> overdue(@RequestParam String asOf) {
        if (!props.testHooks()) {
            throw new DomainException(BillingErrors.SIMULATION_DISABLED, HttpStatus.NOT_FOUND, "Time shift is disabled");
        }
        try {
            return Map.of("overdue", service.markOverdue(Instant.parse(asOf)));
        } catch (DateTimeParseException e) {
            throw new BadRequestException("asOf must be an ISO instant");
        }
    }
}
