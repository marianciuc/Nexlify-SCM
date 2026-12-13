package com.marianciuc.nexifly.users.company;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.ForbiddenException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.users.auth.KeycloakSync;
import com.marianciuc.nexifly.users.auth.SessionStore;
import com.marianciuc.nexifly.users.company.dto.CompanyDtos.DirectoryEntry;
import com.marianciuc.nexifly.users.company.dto.CompanyDtos.Employee;
import com.marianciuc.nexifly.users.company.dto.CompanyDtos.InviteEmployee;
import com.marianciuc.nexifly.users.company.dto.InvitationInfo;
import com.marianciuc.nexifly.users.config.UsersProperties;
import com.marianciuc.nexifly.users.domain.AppUser;
import com.marianciuc.nexifly.users.domain.Company;
import com.marianciuc.nexifly.users.domain.Repositories.AppUserRepository;
import com.marianciuc.nexifly.users.domain.Repositories.CompanyRepository;
import com.marianciuc.nexifly.users.support.AuditLog;
import com.marianciuc.nexifly.users.support.Role;
import com.marianciuc.nexifly.users.subscription.SubscriptionService;
import com.marianciuc.nexifly.users.support.UserEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Company employees and platform staff: invitations (set-password link), roles with the capability compatibility
 * rule (vault 03 §2, 422 ROLE_NOT_ALLOWED_FOR_COMPANY), SoD for platform roles, activation.
 */
@Service
public class EmployeeService {

    private static final Logger log = LoggerFactory.getLogger(EmployeeService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    /** Platform role pairs that one person may not hold (vault 03 §2): VER × FIN. */
    static final List<Set<Role>> SOD_CONFLICTS = List.of(Set.of(Role.VERIFICATION_OFFICER, Role.FINANCE_OFFICER));

    private final AppUserRepository users;
    private final CompanyRepository companies;
    private final SessionStore sessions;
    private final PasswordEncoder encoder;
    private final AuditLog audit;
    private final UserEvents events;
    private final UsersProperties props;
    private final Clock clock;
    private final KeycloakSync keycloakSync;

    public EmployeeService(AppUserRepository users, CompanyRepository companies, SessionStore sessions,
                           PasswordEncoder encoder, AuditLog audit, UserEvents events, UsersProperties props, Clock clock,
                           KeycloakSync keycloakSync) {
        this.keycloakSync = keycloakSync;
        this.users = users;
        this.companies = companies;
        this.sessions = sessions;
        this.encoder = encoder;
        this.audit = audit;
        this.events = events;
        this.props = props;
        this.clock = clock;
    }

    private com.marianciuc.nexifly.users.subscription.SubscriptionService subscriptions;

    @org.springframework.beans.factory.annotation.Autowired
    void setSubscriptions(com.marianciuc.nexifly.users.subscription.SubscriptionService subscriptions) {
        this.subscriptions = subscriptions;
    }

    // ------------------------------------------------------------------------------------ company employees

    @Transactional(readOnly = true)
    public List<Employee> employees(UUID companyId) {
        return users.findAllByCompanyIdOrderByCreatedAtAsc(companyId).stream().filter(u -> !u.isDeleted())
                .map(this::toEmployee).toList();
    }

    /**
     * Who is who in the company: id and name of every member, deactivated and removed ones included (history names
     * them). The name is first + last name; with none stored, the local part of the e-mail address. No e-mail, roles
     * or status leave this method, so any member may read it.
     */
    @Transactional(readOnly = true)
    public List<DirectoryEntry> directory(UUID companyId) {
        return users.findAllByCompanyIdOrderByCreatedAtAsc(companyId).stream().map(u -> {
            String name = u.fullName();
            if (name.isEmpty()) {
                String email = u.getEmail() == null ? "" : u.getEmail();
                int at = email.indexOf('@');
                name = at > 0 ? email.substring(0, at) : email;
            }
            return new DirectoryEntry(u.getId(), name);
        }).toList();
    }

    @Transactional
    public Employee invite(UUID companyId, InviteEmployee req) {
        Company c = company(companyId);
        RoleSelection sel = companyRoles(c, req.roles());
        subscriptions.requireUserSeat(companyId, sel.roles());
        AppUser u = createInvited(c, req.email(), req.name(), sel.roles(), sel.owner(), req.warehouseId(), audit.actorName());
        audit.record("company.user.invite", u.getEmail());
        return toEmployee(u);
    }

    @Transactional
    public Employee updateRoles(UUID companyId, UUID employeeId, Set<String> rawRoles) {
        Company c = company(companyId);
        AppUser u = employee(companyId, employeeId);
        RoleSelection sel = companyRoles(c, rawRoles);
        if (u.getRoles().contains(Role.COMPANY_ADMIN.name()) && !sel.roles().contains(Role.COMPANY_ADMIN.name())) {
            requireAnotherActiveAdmin(companyId, u.getId());
        }
        // a driver-only account holds no seat: adding another role takes one, so the limit is re-checked
        if (!SubscriptionService.takesSeat(u.getRoles()) && SubscriptionService.takesSeat(sel.roles())
                && !AppUser.DEACTIVATED.equals(u.getStatus())) {
            subscriptions.requireUserSeat(companyId);
        }
        u.setRoles(sel.roles());
        u.setOwner(sel.owner());
        u.setUpdatedAt(clock.instant());
        rolesChanged(u);
        audit.record("company.user.roles", u.getEmail());
        return toEmployee(u);
    }

    @Transactional
    public Employee setActive(UUID companyId, UUID employeeId, boolean active) {
        AppUser u = employee(companyId, employeeId);
        if (active) {
            if (AppUser.DEACTIVATED.equals(u.getStatus())) {
                subscriptions.requireUserSeat(companyId, u.getRoles());
                u.setStatus(u.getPasswordHash() == null ? AppUser.INVITED : AppUser.ACTIVE);
            }
        } else {
            if (u.getRoles().contains(Role.COMPANY_ADMIN.name())) {
                requireAnotherActiveAdmin(companyId, u.getId());
            }
            u.setStatus(AppUser.DEACTIVATED);
            sessions.revokeAll(u.getId());
        }
        u.setUpdatedAt(clock.instant());
        rolesChanged(u);
        audit.record(active ? "company.user.activate" : "company.user.deactivate", u.getEmail());
        return toEmployee(u);
    }

    // ------------------------------------------------------------------------------------ platform staff

    /** {@code platform/admin-ops-types.ts:PlatformStaffMember}. */
    public record StaffMember(UUID id, String name, String email, List<String> roles, String status, String gender) {
    }

    @Transactional(readOnly = true)
    public List<StaffMember> staff(UUID platformCompanyId) {
        return users.findAllByCompanyIdOrderByCreatedAtAsc(platformCompanyId).stream()
                .filter(u -> !u.isDeleted() && !AppUser.DEACTIVATED.equals(u.getStatus()))
                .map(this::toStaff).toList();
    }

    @Transactional
    public StaffMember inviteStaff(UUID platformCompanyId, String email, String name, Set<String> codes) {
        Company c = company(platformCompanyId);
        Set<String> roles = platformRoles(codes);
        AppUser u = createInvited(c, email, name, roles, false, null, audit.actorName());
        audit.record("platform.staff.invite", u.getEmail());
        return toStaff(u);
    }

    @Transactional
    public StaffMember updateStaffRoles(UUID platformCompanyId, UUID staffId, Set<String> codes) {
        AppUser u = employee(platformCompanyId, staffId);
        u.setRoles(platformRoles(codes));
        u.setUpdatedAt(clock.instant());
        rolesChanged(u);
        audit.record("platform.staff.roles", u.getEmail());
        return toStaff(u);
    }

    // ------------------------------------------------------------------------------------ invitations

    @Transactional(readOnly = true)
    public InvitationInfo invitation(String token) {
        AppUser u = users.findByInviteToken(token)
                .orElseThrow(() -> new NotFoundException("INVITATION_NOT_FOUND", "Invitation not found"));
        String companyName = u.getCompanyId() == null ? "" : companies.findById(u.getCompanyId()).map(Company::getName).orElse("");
        boolean expired = u.getInviteExpiresAt() != null && u.getInviteExpiresAt().isBefore(clock.instant());
        return new InvitationInfo(token, u.fullName(), u.getEmail(), u.getInvitedBy() == null ? "Nexlify" : u.getInvitedBy(),
                companyName, expired);
    }

    @Transactional
    public void acceptInvitation(String token, String password) {
        AppUser u = users.findByInviteToken(token)
                .orElseThrow(() -> new NotFoundException("INVITATION_NOT_FOUND", "Invitation not found"));
        if (u.getInviteExpiresAt() != null && u.getInviteExpiresAt().isBefore(clock.instant())) {
            throw new DomainException("INVITATION_EXPIRED", HttpStatus.GONE, "The invitation has expired");
        }
        u.setPasswordHash(encoder.encode(password));
        u.setStatus(AppUser.ACTIVE);
        u.setEmailVerified(true);
        u.setInviteToken(null);
        u.setInviteExpiresAt(null);
        u.setUpdatedAt(clock.instant());
        // Keycloak verifies passwords (ADR-005): attributes, roles and the password are synced before commit.
        keycloakSync.activate(u, password);
        rolesChanged(u); // status ACTIVE: consumers (logistic driver profile) learn the account is live
    }

    /** Creates an INVITED user and logs the set-password link (mail delivery belongs to notification). */
    AppUser createInvited(Company c, String rawEmail, String name, Set<String> roles, boolean owner, String warehouseId,
                          String invitedBy) {
        String email = rawEmail.trim().toLowerCase(Locale.ROOT);
        if (users.existsByEmailIgnoreCase(email)) {
            throw new DomainException("EMAIL_TAKEN", HttpStatus.CONFLICT, "E-mail is already registered",
                    List.of(new FieldViolation("email", "EMAIL_TAKEN", "E-mail is already registered")));
        }
        Instant now = clock.instant();
        AppUser u = new AppUser();
        u.setId(UUID.randomUUID());
        u.setCompanyId(c.getId());
        u.setEmail(email);
        u.setFullName(name);
        u.setRoles(new LinkedHashSet<>(roles));
        u.setOwner(owner);
        u.setStatus(AppUser.INVITED);
        u.setWarehouseId(warehouseId);
        u.setInviteToken(token());
        u.setInviteExpiresAt(now.plus(props.inviteTtl()));
        u.setInvitedBy(invitedBy);
        u.setDataProcessingConsent(true);
        u.setCreatedAt(now);
        users.save(u);
        invited(u);
        log.info("Invitation for {} ({}): {}/auth/set-password?token={}", email, c.getName(), props.frontendBaseUrl(),
                u.getInviteToken());
        return u;
    }

    // ------------------------------------------------------------------------------------ helpers

    record RoleSelection(Set<String> roles, boolean owner) {
    }

    /** UI labels (OWNER, COMPANY_ADMIN, BUYER, FINANCE, SALES, WAREHOUSE_*) or canonical names → canonical roles. */
    RoleSelection companyRoles(Company c, Set<String> raw) {
        Set<String> caps = new LinkedHashSet<>(c.getCapabilities());
        caps.addAll(c.getRequestedCapabilities());
        if (subscriptions.transportEnabled(c.getId())) {
            caps.add("CARRY"); // derived from the TRANSPORT module, never stored on the company row
        }
        Set<String> roles = new LinkedHashSet<>();
        boolean owner = false;
        for (String r : raw) {
            if ("OWNER".equalsIgnoreCase(r.trim())) {
                owner = true;
                roles.add(Role.COMPANY_ADMIN.name());
                continue;
            }
            Role role = Role.parse(r).orElseThrow(() -> new ValidationException("ROLE_UNKNOWN", "Unknown role " + r));
            if (role.platformOnly() || !role.allowedFor(caps)) {
                throw new ValidationException("ROLE_NOT_ALLOWED_FOR_COMPANY",
                        "Role " + role.name() + " requires a capability the company does not have",
                        List.of(new FieldViolation("roles", "ROLE_NOT_ALLOWED_FOR_COMPANY", role.name())));
            }
            roles.add(role.name());
        }
        return new RoleSelection(roles, owner);
    }

    Set<String> platformRoles(Set<String> codes) {
        Set<Role> roles = new LinkedHashSet<>();
        for (String code : codes) {
            Role role = Role.parse(code).orElseThrow(() -> new ValidationException("ROLE_UNKNOWN", "Unknown role " + code));
            if (!role.platformOnly()) {
                throw new ValidationException("ROLE_NOT_ALLOWED_FOR_COMPANY", "Only platform roles can be assigned to staff");
            }
            roles.add(role);
        }
        for (Set<Role> conflict : SOD_CONFLICTS) {
            if (roles.containsAll(conflict)) {
                // SOD_CONFLICT is 403 everywhere (note 03 §6 / T-SEC-07), like KybService.requireNotOwnCompany
                throw new ForbiddenException("SOD_CONFLICT", "Role combination violates separation of duties");
            }
        }
        Set<String> names = new LinkedHashSet<>();
        roles.forEach(r -> names.add(r.name()));
        return names;
    }

    Employee toEmployee(AppUser u) {
        List<String> labels = new ArrayList<>();
        if (u.isOwner()) {
            labels.add("OWNER");
        }
        for (String r : u.getRoles()) {
            Role.parse(r).map(Role::companyRole).filter(l -> l != null)
                    .filter(l -> !(u.isOwner() && "COMPANY_ADMIN".equals(l)))
                    .ifPresent(labels::add);
        }
        Long expiresIn = AppUser.INVITED.equals(u.getStatus()) && u.getInviteExpiresAt() != null
                ? Math.max(0, (long) Math.ceil(Duration.between(clock.instant(), u.getInviteExpiresAt()).toMinutes() / 60.0))
                : null;
        int activeSessions = AppUser.ACTIVE.equals(u.getStatus()) ? sessions.sessions(u.getId()).size() : 0;
        return new Employee(u.getId(), u.fullName(), u.getEmail(), labels, u.getStatus(), u.getGender(), expiresIn,
                u.getWarehouseId(), activeSessions, 0);
    }

    StaffMember toStaff(AppUser u) {
        List<String> codes = u.getRoles().stream().map(Role::parse).flatMap(java.util.Optional::stream)
                .filter(Role::platformOnly).map(Role::code).toList();
        return new StaffMember(u.getId(), u.fullName(), u.getEmail(), codes,
                AppUser.INVITED.equals(u.getStatus()) ? "INVITED" : "ACTIVE",
                "f".equals(u.getGender()) ? "female" : "male");
    }

    private void requireAnotherActiveAdmin(UUID companyId, UUID exceptUserId) {
        boolean another = users.findAllByCompanyIdOrderByCreatedAtAsc(companyId).stream()
                .anyMatch(o -> !o.getId().equals(exceptUserId) && AppUser.ACTIVE.equals(o.getStatus())
                        && o.getRoles().contains(Role.COMPANY_ADMIN.name()));
        if (!another) {
            throw new ValidationException("LAST_COMPANY_ADMIN", "The company must keep at least one active administrator");
        }
    }

    private AppUser employee(UUID companyId, UUID employeeId) {
        return users.findByIdAndCompanyId(employeeId, companyId)
                .orElseThrow(() -> new NotFoundException("USER_NOT_FOUND", "Employee not found"));
    }

    private Company company(UUID id) {
        return companies.findById(id).orElseThrow(() -> new NotFoundException("COMPANY_NOT_FOUND", "Company not found"));
    }

    private static String token() {
        byte[] b = new byte[24];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private void rolesChanged(AppUser u) {
        events.userRolesChanged(u.getId(), u.getCompanyId(), u.getEmail(), List.copyOf(u.getRoles()), u.getStatus(),
                u.fullName(), u.getPhone());
    }

    private void invited(AppUser u) {
        events.userInvited(u.getId(), u.getCompanyId(), u.getEmail(), List.copyOf(u.getRoles()), u.getStatus(),
                u.fullName(), u.getPhone());
    }
}
