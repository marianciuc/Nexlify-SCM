package com.marianciuc.nexifly.analytics.web;

import com.marianciuc.nexifly.analytics.service.RiskScoreService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * SCR-607 company risk scores (note 36 §8). Factors of any company: VERIFICATION_OFFICER, FINANCE_OFFICER,
 * PLATFORM_MODERATOR (note 03 §5.1). Path {@code /api/v1/risk/companies} — the gateway must route it to analytics
 * while {@code /api/v1/risk/reviews*} goes to orders.
 */
@RestController
@RequestMapping("/api/v1/risk")
public class RiskController {

    private final RiskScoreService risk;

    public RiskController(RiskScoreService risk) {
        this.risk = risk;
    }

    @GetMapping("/companies")
    @PreAuthorize("hasAnyRole('VERIFICATION_OFFICER','FINANCE_OFFICER','PLATFORM_MODERATOR')")
    public List<Dto.CompanyRiskScore> companies() {
        return risk.companyScores();
    }
}
