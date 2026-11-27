package com.marianciuc.nexifly.orders.directory;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.marianciuc.nexifly.orders.domain.entity.CompanyDirectoryEn;
import com.marianciuc.nexifly.orders.domain.entity.CompanyRiskEn;
import com.marianciuc.nexifly.orders.support.Json;
import com.marianciuc.nexifly.orders.repository.CompanyDirectoryRepository;
import com.marianciuc.nexifly.orders.repository.CompanyRiskRepository;

import tools.jackson.databind.JsonNode;

/** Projections from analytics-events (company_risk) and user-events (company_directory). */
@Component
public class ProjectionHandler {

    private final CompanyRiskRepository risks;
    private final CompanyDirectoryRepository directory;
    private final Clock clock;

    public ProjectionHandler(CompanyRiskRepository risks, CompanyDirectoryRepository directory, Clock clock) {
        this.risks = risks;
        this.directory = directory;
        this.clock = clock;
    }

    public void onCompanyRiskScored(JsonNode p) {
        UUID companyId = Json.uuid(p, "companyId");
        String tier = Json.str(p, "tier");
        if (companyId == null || tier == null) return;
        CompanyRiskEn r = risks.findById(companyId).orElseGet(CompanyRiskEn::new);
        r.setCompanyId(companyId);
        r.setTier(tier);
        r.setScore(Json.has(p, "score") ? new BigDecimal(p.path("score").asString()) : null);
        r.setAgeDays(Json.has(p, "ageDays") ? p.path("ageDays").asInt() : null);
        Instant computed = Json.instant(p, "computedAt");
        r.setComputedAt(computed == null ? clock.instant() : computed);
        risks.save(r);
    }

    /** CompanyRegistered / CompanyVerified / CompanyBlocked; blocking cancels unpaid orders (note 08 §8). */
    public void onCompanyStatus(JsonNode p, String forcedStatus, String eventType) {
        UUID companyId = Json.uuid(p, "companyId");
        if (companyId == null) return;
        Instant now = clock.instant();
        CompanyDirectoryEn c = directory.findById(companyId).orElseGet(() -> {
            CompanyDirectoryEn n = new CompanyDirectoryEn();
            n.setCompanyId(companyId);
            n.setName("");
            n.setLegalName("");
            n.setNip("");
            n.setCity("");
            n.setAddress("");
            n.setStatus("PENDING");
            n.setCreatedAt(now);
            return n;
        });
        if (Json.str(p, "name") != null) c.setName(Json.str(p, "name"));
        if (Json.str(p, "legalName") != null) c.setLegalName(Json.str(p, "legalName"));
        if (Json.str(p, "taxId") != null) c.setNip(Json.str(p, "taxId"));
        if (Json.str(p, "city") != null) c.setCity(Json.str(p, "city"));
        String status = forcedStatus != null ? forcedStatus : Json.str(p, "status");
        if (status != null && Set.of("NOT_VERIFIED", "PENDING", "VERIFIED", "REJECTED", "BLOCKED").contains(status)) {
            c.setStatus(status);
        }
        c.setUpdatedAt(now);
        directory.save(c);
        // CompanyBlocked also cancels unpaid orders: saga.BlockedCompanyOrders, called by the listener after this.
    }
}
