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

    public void verificationChecked(Company c, UUID caseId, String kind, int points, String tier, List<String> flags,
                                    String checksStatus) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("companyId", c.getId());
        p.put("caseId", caseId);
        p.put("kind", kind);
        p.put("points", points);
        p.put("kybTier", tier);
        p.put("flags", flags);
        p.put("checksStatus", checksStatus);
        outbox.write("Company", c.getId(), TOPIC, "CompanyVerificationChecked", 1, c.getId(), p);
    }

    /** Note 37 §8: {@code reason} = PERIODIC | REGISTRY_CHANGE | BANK_CHANGE | MANUAL. */
    public void companyReverificationRequired(Company c, String reason, Instant dueAt, List<String> changes) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("companyId", c.getId());
        p.put("reason", reason);
        p.put("dueAt", dueAt);
        p.put("changes", changes);
        outbox.write("Company", c.getId(), TOPIC, "CompanyReverificationRequired", 1, c.getId(), p);
    }

    /**
     * WS-0: computed entitlements of a company; consumers keep the highest {@code version}. Qualified names instead of
     * imports keep the line numbers above stable for the frozen ArchUnit cycle store (ordered by line).
     */
    public void entitlementsChanged(UUID companyId, long version, com.marianciuc.nexifly.commons.plan.Entitlements e) {
        outbox.write("Company", companyId, TOPIC, com.marianciuc.nexifly.commons.plan.EntitlementsPayload.EVENT_TYPE, 1,
                companyId, com.marianciuc.nexifly.commons.plan.EntitlementsPayload.of(companyId, version, e));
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
        String status = u.getStatus();
        p.put("active", AppUser.ACTIVE.equals(status));
        // INVITED | ACTIVE | DEACTIVATED (additive, version 1): a deactivation is no longer an invitation
        p.put("status", status);
        com.marianciuc.nexifly.commons.context.TenantContext.current()
                .map(com.marianciuc.nexifly.commons.context.CurrentUser::email)
                .filter(e -> e != null && !e.isBlank()).ifPresent(e -> p.put("changedByEmail", e));
        outbox.write("User", u.getId(), TOPIC, type, p);
    }

    /** {@link #userInvited(AppUser)} with the display data of the user; plain types only (no domain dependency). */
    public void userInvited(UUID userId, UUID companyId, String email, List<String> roles, String status, String name,
                            String phone) {
        userEvent("UserInvited", userId, companyId, email, roles, status, name, phone);
    }

    /** {@link #userRolesChanged(AppUser)} with the display data of the user; plain types only. */
    public void userRolesChanged(UUID userId, UUID companyId, String email, List<String> roles, String status,
                                 String name, String phone) {
        userEvent("UserRolesChanged", userId, companyId, email, roles, status, name, phone);
    }

    private void userEvent(String type, UUID userId, UUID companyId, String email, List<String> roles, String status,
                           String name, String phone) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("userId", userId);
        p.put("companyId", companyId);
        p.put("email", email);
        p.put("roles", List.copyOf(roles));
        p.put("active", "ACTIVE".equals(status));
        p.put("status", status);
        if (name != null && !name.isBlank()) {
            p.put("name", name);
        }
        if (phone != null && !phone.isBlank()) {
            p.put("phone", phone);
        }
        com.marianciuc.nexifly.commons.context.TenantContext.current()
                .map(com.marianciuc.nexifly.commons.context.CurrentUser::email)
                .filter(e -> e != null && !e.isBlank()).ifPresent(e -> p.put("changedByEmail", e));
        outbox.write("User", userId, TOPIC, type, p);
    }
}
