package com.marianciuc.nexifly.users.admin;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.users.admin.PlatformCompanyDtos.BlockCompanyRequest;
import com.marianciuc.nexifly.users.admin.PlatformCompanyDtos.CompaniesStats;
import com.marianciuc.nexifly.users.admin.PlatformCompanyDtos.PlatformCompany;
import com.marianciuc.nexifly.users.admin.PlatformCompanyDtos.UnblockCompanyRequest;
import com.marianciuc.nexifly.users.company.EmployeeService;
import com.marianciuc.nexifly.users.company.EmployeeService.StaffMember;
import com.marianciuc.nexifly.users.domain.AuditEntry;
import com.marianciuc.nexifly.users.domain.Repositories.AuditEntryRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Platform workspace endpoints of users (map §2): {@code /admin/companies*}, {@code /platform/staff*},
 * {@code /platform/settings}, {@code /audit/entries}. Roles per vault 03 §5.1.
 */
@RestController
public class PlatformAdminController {

    private static final String COMPANIES_READ =
            "hasAnyRole('PLATFORM_ADMIN','PLATFORM_MODERATOR','VERIFICATION_OFFICER','FINANCE_OFFICER')";

    private final AdminCompanyService companies;
    private final EmployeeService employees;
    private final AuditEntryRepository audit;
    private final PlatformSettings settings;

    public PlatformAdminController(AdminCompanyService companies, EmployeeService employees, AuditEntryRepository audit,
                                   PlatformSettings settings) {
        this.companies = companies;
        this.employees = employees;
        this.audit = audit;
        this.settings = settings;
    }

    // ------------------------------------------------------------------------------ companies

    @GetMapping("/api/v1/admin/companies")
    @PreAuthorize(COMPANIES_READ)
    public List<PlatformCompany> companies() {
        return companies.list();
    }

    @GetMapping("/api/v1/admin/companies/stats")
    @PreAuthorize(COMPANIES_READ)
    public CompaniesStats stats() {
        return companies.stats();
    }

    @GetMapping("/api/v1/admin/companies/{companyId}")
    @PreAuthorize(COMPANIES_READ)
    public PlatformCompany company(@PathVariable UUID companyId) {
        return companies.get(companyId);
    }

    @PostMapping("/api/v1/admin/companies/{companyId}/block")
    @PreAuthorize("hasRole('PLATFORM_MODERATOR')")
    public PlatformCompany block(@PathVariable UUID companyId, @Valid @RequestBody BlockCompanyRequest body) {
        return companies.block(companyId, body.reason(), body.note());
    }

    @PostMapping("/api/v1/admin/companies/{companyId}/unblock")
    @PreAuthorize("hasRole('PLATFORM_MODERATOR')")
    public PlatformCompany unblock(@PathVariable UUID companyId, @Valid @RequestBody UnblockCompanyRequest body) {
        return companies.unblock(companyId, body.note());
    }

    // ------------------------------------------------------------------------------ staff

    public record InviteStaffRequest(@NotBlank @Email String email, @NotBlank String name, @NotEmpty Set<String> roles) {
    }

    public record UpdateStaffRolesRequest(@NotEmpty Set<String> roles) {
    }

    @GetMapping("/api/v1/platform/staff")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public List<StaffMember> staff() {
        return employees.staff(TenantContext.requireCompanyId());
    }

    @PostMapping("/api/v1/platform/staff/invitations")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public StaffMember inviteStaff(@Valid @RequestBody InviteStaffRequest body) {
        return employees.inviteStaff(TenantContext.requireCompanyId(), body.email(), body.name(), body.roles());
    }

    @PutMapping("/api/v1/platform/staff/{staffId}/roles")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public StaffMember staffRoles(@PathVariable UUID staffId, @Valid @RequestBody UpdateStaffRolesRequest body) {
        return employees.updateStaffRoles(TenantContext.requireCompanyId(), staffId, body.roles());
    }

    // ------------------------------------------------------------------------------ subscriptions

    private com.marianciuc.nexifly.users.subscription.SubscriptionService subscriptions;

    @org.springframework.beans.factory.annotation.Autowired
    void setSubscriptions(com.marianciuc.nexifly.users.subscription.SubscriptionService subscriptions) {
        this.subscriptions = subscriptions;
    }

    /** Sets any plan of any company (support, sales deals): no downgrade check. */
    @PutMapping("/api/v1/platform/companies/{companyId}/subscription")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public com.marianciuc.nexifly.users.subscription.SubscriptionDtos.SubscriptionView setSubscription(
            @PathVariable UUID companyId,
            @Valid @RequestBody com.marianciuc.nexifly.users.subscription.SubscriptionDtos.ChangeSubscription body) {
        companies.get(companyId);
        return subscriptions.changeAndView(companyId, body.plan(), body.modulesOrEmpty(), true);
    }

    // ------------------------------------------------------------------------------ settings & audit

    @GetMapping("/api/v1/platform/settings")
    @PreAuthorize("isAuthenticated() and principal.hasCapability('PLATFORM')")
    public PlatformSettings settings() {
        return settings;
    }

    @GetMapping("/api/v1/audit/entries")
    @PreAuthorize("hasAnyRole('PLATFORM_ADMIN','PLATFORM_MODERATOR')")
    @Transactional(readOnly = true)
    public List<AuditEntry> auditEntries() {
        return audit.findTop500ByOrderByAtDesc();
    }
}
