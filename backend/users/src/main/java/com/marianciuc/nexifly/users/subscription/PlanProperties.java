package com.marianciuc.nexifly.users.subscription;

import java.util.Map;
import java.util.Set;

import com.marianciuc.nexifly.commons.plan.Plan;
import com.marianciuc.nexifly.commons.plan.PlanFeature;
import com.marianciuc.nexifly.commons.plan.PlanModule;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Plan catalogue ({@code nexlify.plans}, WS-0). A {@code null} limit = unlimited.
 *
 * @param plans   price (zł/month) and limits/features of each plan
 * @param modules whether a module can be switched on yet and how it is billed
 */
@ConfigurationProperties("nexlify.plans")
public record PlanProperties(Map<Plan, PlanDef> plans, Map<PlanModule, ModuleDef> modules) {

    public record PlanDef(int pricePln, Integer maxWarehouses, Integer maxUsers, Integer maxDocumentsPerMonth,
                          @DefaultValue Set<PlanFeature> features) {
    }

    /** @param pricing COMMISSION | PER_VEHICLE | PER_LABEL | PARTNER_FEE; @param pricePlnPerVehicle zl per vehicle and month (PER_VEHICLE), display only until WS-8 */
    public record ModuleDef(@DefaultValue("false") boolean available, String pricing, Integer pricePlnPerVehicle) {
    }
}
