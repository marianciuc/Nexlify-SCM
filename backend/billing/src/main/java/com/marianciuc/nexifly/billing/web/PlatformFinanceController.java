package com.marianciuc.nexifly.billing.web;

import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.finance.PlatformFinanceService;
import com.marianciuc.nexifly.billing.web.dto.FinanceDtos;
import com.marianciuc.nexifly.commons.context.TenantContext;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Platform finance workspace (SCR-601…608, Figma page 06). Gateway: route {@code /api/v1/platform/finance/**} here. */
@RestController
@RequestMapping("/api/v1/platform/finance")
@PreAuthorize("hasAnyRole('FINANCE_OFFICER','PLATFORM_ADMIN')")
@RequiredArgsConstructor
public class PlatformFinanceController {

    private final PlatformFinanceService finance;

    @GetMapping("/summary")
    public FinanceDtos.PlatformFinanceSummary summary(@RequestParam(required = false) String period) {
        return finance.summary(period);
    }

    @GetMapping("/commissions")
    public List<FinanceDtos.CommissionAccrual> commissions() {
        return finance.accruals();
    }

    @GetMapping("/rates")
    public List<FinanceDtos.CommissionRate> rates() {
        return finance.rates();
    }

    @PostMapping("/rates")
    public FinanceDtos.CommissionRate setRate(@Valid @RequestBody FinanceDtos.SetCommissionRateInput input,
                                              @RequestHeader(value = "X-User-Email", required = false) String email) {
        String by = email != null ? email : TenantContext.require().userId() == null ? null : TenantContext.require().userId().toString();
        return finance.setRate(input, by);
    }

    @GetMapping("/rates/history")
    public List<FinanceDtos.CommissionRateChange> rateHistory() {
        return finance.rateHistory();
    }

    @GetMapping("/transfers")
    @PreAuthorize("hasAnyRole('FINANCE_OFFICER','PLATFORM_ADMIN','PLATFORM_MODERATOR')")
    public List<FinanceDtos.BankTransfer> transfers() {
        return finance.transfers();
    }

    @GetMapping("/transfers/stats")
    @PreAuthorize("hasAnyRole('FINANCE_OFFICER','PLATFORM_ADMIN','PLATFORM_MODERATOR')")
    public FinanceDtos.BankTransferStats transferStats() {
        return finance.transferStats();
    }

    @PostMapping("/transfers/{transferId}/assign")
    public FinanceDtos.BankTransfer assign(@PathVariable UUID transferId,
                                           @Valid @RequestBody FinanceDtos.AssignTransferInput input) {
        return finance.assign(transferId, input.invoiceNumber());
    }

    @GetMapping("/refunds")
    public List<FinanceDtos.ManualRefund> refunds() {
        return finance.manualRefunds();
    }

    @PostMapping("/refunds/{refundId}/execute")
    public FinanceDtos.ManualRefund execute(@PathVariable String refundId) {
        return finance.execute(refundId);
    }
}
