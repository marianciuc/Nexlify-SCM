package com.marianciuc.nexifly.users.support;

import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import com.marianciuc.nexifly.users.domain.AppUser;
import com.marianciuc.nexifly.users.domain.Company;
import org.springframework.stereotype.Component;

/** Producer of {@code user-events} via the commons outbox (vault 06 §… and 37 §8). Call inside the transaction. */
@Component
public class UserEvents {

    public static final String TOPIC = "user-events";

    private final OutboxWriter outbox;

    public UserEvents(OutboxWriter outbox) {
        this.outbox = outbox;
    }

    public void companyRegistered(Company c) {
        company("CompanyRegistered", c, Map.of());
    }

    public void companyVerified(Company c, Instant verifiedAt, LocalDate nextReverificationAt) {
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("kybTier", c.getKybTier() == null ? null : c.getKybTier().name());
        extra.put("verifiedAt", verifiedAt);
        extra.put("nextReverificationAt", nextReverificationAt);
        company("CompanyVerified", c, extra);
    }

    public void companyBlocked(Company c, String reason) {
        company("CompanyBlocked", c, Map.of("reason", reason));
    }

    public void companyUnblocked(Company c) {
        company("CompanyUnblocked", c, Map.of());
    }

    public void verificationChecked(Company c, UUID caseId, String kind, int points, String tier, List<String> flags) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("companyId", c.getId());
        p.put("caseId", caseId);
        p.put("kind", kind);
        p.put("points", points);
        p.put("kybTier", tier);
        p.put("flags", flags);
        p.put("checksStatus", "COMPLETED");
        outbox.write("Company", c.getId(), TOPIC, "CompanyVerificationChecked", p);
    }

    public void userInvited(AppUser u) {
        user("UserInvited", u);
    }

    public void userRolesChanged(AppUser u) {
        user("UserRolesChanged", u);
    }

    private void company(String type, Company c, Map<String, Object> extra) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("companyId", c.getId());
        p.put("name", c.getName());
        p.put("city", c.getCity());
        p.put("capabilities", List.copyOf(c.getCapabilities()));
        p.put("taxId", c.getNip());
        p.putAll(extra);
        outbox.write("Company", c.getId(), TOPIC, type, p);
    }

    private void user(String type, AppUser u) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("userId", u.getId());
        p.put("companyId", u.getCompanyId());
        p.put("email", u.getEmail());
        p.put("roles", List.copyOf(u.getRoles() == null ? Set.of() : u.getRoles()));
        p.put("active", AppUser.ACTIVE.equals(u.getStatus()));
        outbox.write("User", u.getId(), TOPIC, type, p);
    }
}
