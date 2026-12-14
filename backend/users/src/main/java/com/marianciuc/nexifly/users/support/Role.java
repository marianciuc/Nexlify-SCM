package com.marianciuc.nexifly.users.support;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Canonical role model (vault 10-Requirements/03 §2 and §5.1, frontend {@code lib/access/roles.ts}).
 * Legacy roles (ADMIN, CUSTOMER, SUPPLIER, …) do not exist.
 *
 * @param-like code        short matrix code used by the platform screens (ADM, VER, …)
 * @param-like companyRole label used by the company employee screen ({@code company/types.ts:CompanyRole}); null for platform roles
 */
public enum Role {
    COMPANY_ADMIN("OWN", "COMPANY_ADMIN", false, List.of()),
    PURCHASER("BUY", "BUYER", false, List.of(Set.of("BUY"))),
    SALES_MANAGER("SAL", "SALES", false, List.of(Set.of("SELL"))),
    WAREHOUSE_OPERATOR("WOP", "WAREHOUSE_OPERATOR", false, List.of()),
    WAREHOUSE_SUPERVISOR("WSV", "WAREHOUSE_SUPERVISOR", false, List.of()),
    COMPANY_FINANCE("CFN", "FINANCE", false, List.of(Set.of("BUY"), Set.of("SELL"))),
    FLEET_MANAGER("FLM", "FLEET_MANAGER", false, List.of(Set.of("CARRY"))),
    FLEET_DRIVER("FDR", "FLEET_DRIVER", false, List.of(Set.of("CARRY"))),
    PLATFORM_ADMIN("ADM", null, true, List.of(Set.of("PLATFORM"))),
    VERIFICATION_OFFICER("VER", null, true, List.of(Set.of("PLATFORM"))),
    CATALOG_MODERATOR("CAT", null, true, List.of(Set.of("PLATFORM"))),
    LOGISTICS_PLANNER("PLN", null, true, List.of(Set.of("PLATFORM", "CARRY"))),
    LOGISTICS_OPERATOR("DSP", null, true, List.of(Set.of("PLATFORM", "CARRY"))),
    HUB_OPERATOR("HUB", null, true, List.of(Set.of("PLATFORM", "CARRY"))),
    DRIVER("DRV", null, true, List.of(Set.of("PLATFORM", "CARRY"))),
    FINANCE_OFFICER("FIN", null, true, List.of(Set.of("PLATFORM"))),
    PLATFORM_MODERATOR("MOD", null, true, List.of(Set.of("PLATFORM")));

    private final String code;
    private final String companyRole;
    private final boolean platformOnly;
    /** Outer list = any of; inner set = all of. Empty = any company. */
    private final List<Set<String>> requiredCapabilities;

    Role(String code, String companyRole, boolean platformOnly, List<Set<String>> requiredCapabilities) {
        this.code = code;
        this.companyRole = companyRole;
        this.platformOnly = platformOnly;
        this.requiredCapabilities = requiredCapabilities;
    }

    public String code() {
        return code;
    }

    public String companyRole() {
        return companyRole;
    }

    public boolean platformOnly() {
        return platformOnly;
    }

    public boolean allowedFor(Set<String> capabilities) {
        return requiredCapabilities.isEmpty()
                || requiredCapabilities.stream().anyMatch(capabilities::containsAll);
    }

    /** Accepts canonical names, short codes, {@code ROLE_} prefix and company-screen labels (BUYER, SALES, FINANCE). */
    public static Optional<Role> parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String v = raw.trim().toUpperCase(Locale.ROOT).replaceFirst("^ROLE_", "");
        return Arrays.stream(values())
                .filter(r -> r.name().equals(v) || r.code.equals(v) || v.equals(r.companyRole))
                .findFirst();
    }

    public static Role fromCode(String code) {
        return Arrays.stream(values()).filter(r -> r.code.equals(code)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown role code " + code));
    }
}
