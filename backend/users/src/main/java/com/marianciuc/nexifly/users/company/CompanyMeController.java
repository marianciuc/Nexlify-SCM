package com.marianciuc.nexifly.users.company;

import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.users.company.dto.CompanyDtos.ChangeBankAccount;
import com.marianciuc.nexifly.users.company.dto.CompanyDtos.CompanyAddress;
import com.marianciuc.nexifly.users.company.dto.CompanyDtos.CompanyProfile;
import com.marianciuc.nexifly.users.company.dto.CompanyDtos.CompanyStatus;
import com.marianciuc.nexifly.users.company.dto.CompanyDtos.DirectoryEntry;
import com.marianciuc.nexifly.users.company.dto.CompanyDtos.Employee;
import com.marianciuc.nexifly.users.company.dto.CompanyDtos.InviteEmployee;
import com.marianciuc.nexifly.users.company.dto.CompanyDtos.SaveAddress;
import com.marianciuc.nexifly.users.company.dto.CompanyDtos.UpdateCompanyProfile;
import com.marianciuc.nexifly.users.company.dto.CompanyDtos.UpdateRoles;
import com.marianciuc.nexifly.users.kyb.KybDtos.CompanyVerification;
import com.marianciuc.nexifly.users.kyb.KybDtos.UploadDocumentRequest;
import com.marianciuc.nexifly.users.kyb.KybService;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v1/companies/me/**}: the tenant is always the verified JWT claim {@code company_id} (map §14.5), so a
 * foreign company is unreachable by construction; employee/location ids of another tenant → 404.
 */
@RestController
@RequestMapping("/api/v1/companies/me")
@PreAuthorize("isAuthenticated()")
public class CompanyMeController {

    private static final String ADMIN = "hasRole('COMPANY_ADMIN')";

    private final CompanyService companies;
    private final EmployeeService employees;
    private final LocationService locations;
    private final KybService kyb;

    public CompanyMeController(CompanyService companies, EmployeeService employees, LocationService locations,
                               KybService kyb) {
        this.companies = companies;
        this.employees = employees;
        this.locations = locations;
        this.kyb = kyb;
    }

    private static UUID tenant() {
        return TenantContext.requireCompanyId();
    }

    @GetMapping
    public CompanyStatus status() {
        return companies.status(tenant());
    }

    @GetMapping("/profile")
    public CompanyProfile profile() {
        return companies.profile(tenant());
    }

    @PutMapping("/profile")
    @PreAuthorize(ADMIN)
    public CompanyProfile updateProfile(@Valid @RequestBody UpdateCompanyProfile body) {
        return companies.updateProfile(tenant(), body);
    }

    @PutMapping("/bank-account")
    @PreAuthorize(ADMIN)
    public CompanyProfile bankAccount(@Valid @RequestBody ChangeBankAccount body) {
        return companies.changeBankAccount(tenant(), body);
    }


    // ------------------------------------------------------------------------------ verification (KYB)

    @GetMapping("/verification")
    @PreAuthorize(ADMIN)
    public CompanyVerification verification() {
        return kyb.companyVerification(tenant());
    }

    /** Former JSON metadata-only upload: answers 415 DOCUMENT_MULTIPART_REQUIRED (the file goes as multipart). */
    @PostMapping("/verification/documents")
    @PreAuthorize(ADMIN)
    public CompanyVerification uploadDocument(@Valid @RequestBody UploadDocumentRequest body) {
        return kyb.uploadDocument(tenant(), body);
    }

    @PostMapping("/verification/submit")
    @PreAuthorize(ADMIN)
    public CompanyVerification submit() {
        return kyb.submit(tenant());
    }

    // ------------------------------------------------------------------------------ employees

    @GetMapping("/users")
    @PreAuthorize(ADMIN)
    public List<Employee> employees() {
        return employees.employees(tenant());
    }

    /** Id and name of every member of the caller's company, for any authenticated member (who/when in the UI). */
    @GetMapping("/users/directory")
    public List<DirectoryEntry> directory() {
        return employees.directory(tenant());
    }

    @PostMapping("/users/invitations")
    @PreAuthorize(ADMIN)
    public Employee invite(@Valid @RequestBody InviteEmployee body) {
        return employees.invite(tenant(), body);
    }

    @PutMapping("/users/{employeeId}/roles")
    @PreAuthorize(ADMIN)
    public Employee roles(@PathVariable UUID employeeId, @Valid @RequestBody UpdateRoles body) {
        return employees.updateRoles(tenant(), employeeId, body.roles());
    }

    @PostMapping("/users/{employeeId}/activate")
    @PreAuthorize(ADMIN)
    public Employee activate(@PathVariable UUID employeeId) {
        return employees.setActive(tenant(), employeeId, true);
    }

    @PostMapping("/users/{employeeId}/deactivate")
    @PreAuthorize(ADMIN)
    public Employee deactivate(@PathVariable UUID employeeId) {
        return employees.setActive(tenant(), employeeId, false);
    }

    // ------------------------------------------------------------------------------ locations

    @GetMapping("/locations")
    public List<CompanyAddress> locations() {
        return locations.list(tenant());
    }

    @PostMapping("/locations")
    @PreAuthorize(ADMIN)
    public CompanyAddress createLocation(@Valid @RequestBody SaveAddress body) {
        return locations.create(tenant(), body);
    }

    @PutMapping("/locations/{id}")
    @PreAuthorize(ADMIN)
    public CompanyAddress updateLocation(@PathVariable UUID id, @Valid @RequestBody SaveAddress body) {
        return locations.update(tenant(), id, body);
    }

    @PostMapping("/locations/{addressId}/default")
    @PreAuthorize(ADMIN)
    public CompanyAddress defaultLocation(@PathVariable UUID addressId) {
        return locations.makeDefault(tenant(), addressId);
    }
}
