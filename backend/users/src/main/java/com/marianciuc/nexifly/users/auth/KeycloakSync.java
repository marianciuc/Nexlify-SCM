package com.marianciuc.nexifly.users.auth;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.users.domain.AppUser;
import com.marianciuc.nexifly.users.domain.Company;
import com.marianciuc.nexifly.users.domain.Repositories.AppUserRepository;
import com.marianciuc.nexifly.users.domain.Repositories.CompanyRepository;
import com.marianciuc.nexifly.users.subscription.SubscriptionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;

/**
 * users is the source of truth for identity, Keycloak is synced (ADR-005): user attributes {@code nexlify_user_id},
 * {@code company_id}, {@code company_capabilities} (→ JWT claims {@code user_id}, {@code company_id},
 * {@code capabilities}), realm roles and the enabled flag. Idempotent (full state every time), so it is safe to run
 * from the {@code user-events} consumer with retries ({@link KeycloakSyncListener}), and again as self-healing when
 * a login token does not match the database ({@link AuthService}).
 */
@Component
public class KeycloakSync {

    private static final Logger log = LoggerFactory.getLogger(KeycloakSync.class);

    private final KeycloakAdminClient admin;
    private final AppUserRepository users;
    private final CompanyRepository companies;
    private final SubscriptionService subscriptions;

    public KeycloakSync(KeycloakAdminClient admin, AppUserRepository users, CompanyRepository companies,
                        SubscriptionService subscriptions) {
        this.subscriptions = subscriptions;
        this.admin = admin;
        this.users = users;
        this.companies = companies;
    }

    /** Syncs one user by id; unknown ids are ignored. */
    @Transactional(readOnly = true)
    public void syncUser(UUID userId) {
        users.findById(userId).ifPresent(this::syncUser);
    }

    /** Syncs every user of a company (capability change: verification, block, unblock). */
    @Transactional(readOnly = true)
    public void syncCompany(UUID companyId) {
        List<AppUser> members = users.findAllByCompanyIdOrderByCreatedAtAsc(companyId);
        members.forEach(this::syncUser);
        log.info("Keycloak sync: company {} ({} users)", companyId, members.size());
    }

    /** @return Keycloak id of the (created or updated) user */
    public String syncUser(AppUser user) {
        Company company = user.getCompanyId() == null ? null : companies.findById(user.getCompanyId()).orElse(null);
        boolean market = company != null && subscriptions.marketEnabled(company.getId());
        boolean transport = company != null && subscriptions.transportEnabled(company.getId());
        Map<String, Object> rep = representation(user, company, market, transport);
        String id = admin.findUserIdByEmail(user.getEmail()).orElse(null);
        if (id == null) {
            try {
                id = admin.createUser(rep);
                log.info("Keycloak sync: created {} ({})", user.getEmail(), user.getId());
            } catch (HttpClientErrorException.Conflict e) {
                // the invitation event and the activation sync a new user at the same time: the other one created it
                id = admin.findUserIdByEmail(user.getEmail()).orElseThrow(() -> e);
                admin.updateUser(id, rep);
            }
        } else {
            admin.updateUser(id, rep);
        }
        admin.setRealmRoles(id, roles(user));
        log.debug("Keycloak sync: {} → roles {}, capabilities {}", user.getEmail(), roles(user),
                CompanyCapabilities.effective(company, market, transport));
        return id;
    }

    /**
     * Activation (accepted invitation): full sync plus the chosen password. Runs synchronously inside the activation
     * transaction, so a Keycloak failure rolls the activation back and the user can simply retry.
     */
    public void activate(AppUser user, String password) {
        try {
            admin.resetPassword(syncUser(user), password);
        } catch (RestClientException | IllegalStateException e) {
            log.error("Keycloak sync FAILED while activating {} ({}): {}", user.getEmail(), user.getId(), e.getMessage());
            throw new DomainException("IDENTITY_PROVIDER_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE,
                    "The identity provider is unavailable, please try again");
        }
    }

    static Set<String> roles(AppUser user) {
        Set<String> roles = new LinkedHashSet<>(user.getRoles() == null ? Set.of() : user.getRoles());
        return roles;
    }

    static Map<String, Object> representation(AppUser user, Company company, boolean marketEnabled,
                                              boolean transportEnabled) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("nexlify_user_id", List.of(user.getId().toString()));
        attributes.put("company_id", user.getCompanyId() == null ? List.of() : List.of(user.getCompanyId().toString()));
        attributes.put("company_capabilities", CompanyCapabilities.effective(company, marketEnabled, transportEnabled));
        Map<String, Object> rep = new LinkedHashMap<>();
        rep.put("username", user.getEmail());
        rep.put("email", user.getEmail());
        rep.put("firstName", user.getFirstName() == null ? "" : user.getFirstName());
        rep.put("lastName", user.getLastName() == null ? "" : user.getLastName());
        rep.put("emailVerified", true);
        rep.put("enabled", !AppUser.DEACTIVATED.equals(user.getStatus()) && !user.isDeleted());
        rep.put("attributes", attributes);
        return rep;
    }
}
