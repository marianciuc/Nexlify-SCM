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

    /**
     * Upserts the buyer's tier and {@code computed_at} on every event, including analytics' daily heartbeat with an
     * unchanged tier (note 36 §6), which is what keeps R8 (older than 48 h → tier C) from firing for quiet buyers.
     * An event computed before the stored row (redelivery, replay) is ignored, so the projection never moves back.
     */
    public void onCompanyRiskScored(JsonNode p) {
        UUID companyId = Json.uuid(p, "companyId");
        String tier = Json.str(p, "tier");
        if (companyId == null || tier == null) return;
        Instant computed = Json.instant(p, "computedAt");
        if (computed == null) computed = clock.instant();
        CompanyRiskEn r = risks.findById(companyId).orElseGet(CompanyRiskEn::new);
        if (r.getComputedAt() != null && computed.isBefore(r.getComputedAt())) return;
        r.setCompanyId(companyId);
        r.setTier(tier);
        r.setScore(Json.has(p, "score") ? new BigDecimal(p.path("score").asString()) : null);
        r.setAgeDays(Json.has(p, "ageDays") ? p.path("ageDays").asInt() : null);
        r.setComputedAt(computed);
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
