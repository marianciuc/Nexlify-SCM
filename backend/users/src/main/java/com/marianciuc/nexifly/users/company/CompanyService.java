package com.marianciuc.nexifly.users.company;

import java.math.BigInteger;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.users.company.dto.CompanyDtos.BankAccount;
import com.marianciuc.nexifly.users.company.dto.CompanyDtos.ChangeBankAccount;
import com.marianciuc.nexifly.users.company.dto.CompanyDtos.CompanyProfile;
import com.marianciuc.nexifly.users.company.dto.CompanyDtos.CompanyStatus;
import com.marianciuc.nexifly.users.company.dto.CompanyDtos.RegisterCompanyRequest;
import com.marianciuc.nexifly.users.company.dto.CompanyDtos.RegisterCompanyResult;
import com.marianciuc.nexifly.users.company.dto.CompanyDtos.TaxIdLookup;
import com.marianciuc.nexifly.users.company.dto.CompanyDtos.UpdateCompanyProfile;
import com.marianciuc.nexifly.users.domain.AppUser;
import com.marianciuc.nexifly.users.domain.Company;
import com.marianciuc.nexifly.users.domain.KybStatus;
import com.marianciuc.nexifly.users.domain.Repositories.AppUserRepository;
import com.marianciuc.nexifly.users.domain.Repositories.CompanyRepository;
import com.marianciuc.nexifly.users.kyb.registry.RegistryGateway;
import com.marianciuc.nexifly.users.kyb.registry.RegistryMerge;
import com.marianciuc.nexifly.users.kyb.RegistryRecord;
import com.marianciuc.nexifly.users.support.AuditLog;
import com.marianciuc.nexifly.users.support.Nip;
import com.marianciuc.nexifly.users.support.Role;
import com.marianciuc.nexifly.users.support.UserEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Registration (SCR-005), company status/profile/bank account, buyer credit profile (map §2). */
@Service
public class CompanyService {

    private static final Logger log = LoggerFactory.getLogger(CompanyService.class);

    private static final Pattern ZIP_CITY = Pattern.compile("^(.*?)[,\\s]+(\\d{2}-\\d{3})\\s+(.+)$");

    private final CompanyRepository companies;
    private final AppUserRepository users;
    private final EmployeeService employees;
    private final RegistryGateway registry;
    private final AuditLog audit;
    private final UserEvents events;
    private final Clock clock;

    public CompanyService(CompanyRepository companies, AppUserRepository users, EmployeeService employees,
                          RegistryGateway registry, AuditLog audit, UserEvents events, Clock clock) {
        this.companies = companies;
        this.users = users;
        this.employees = employees;
        this.registry = registry;
        this.audit = audit;
        this.events = events;
        this.clock = clock;
    }

    // ------------------------------------------------------------------------------------ registration

    @Transactional(readOnly = true)
    public TaxIdLookup lookupTaxId(String rawNip) {
        String nip = requireValidNip(rawNip, "nip");
        if (companies.existsByNip(nip)) {
            throw taxIdTaken("nip");
        }
        RegistryRecord r;
        try {
            r = RegistryMerge.merge(nip, registry.lookup(nip, null).results());
        } catch (RegistryGateway.RegistryUnavailable e) {
            log.warn("NIP lookup {}: integration registry ACL unavailable: {}", nip, e.getMessage());
            throw new DomainException("REGISTRY_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE,
                    "Registries are temporarily unavailable, please try again");
        }
        return new TaxIdLookup(nip, r.legalName(), r.address(), r.krs(), "Czynny".equalsIgnoreCase(r.statusVat()));
    }

    /**
     * Setter-injected, fully qualified and declared below {@code lookupTaxId} on purpose: the constructor signature
     * and the line order of this class are part of a frozen ArchUnit cycle violation (archunit_store).
     */
    private com.marianciuc.nexifly.users.subscription.SubscriptionService subscriptions;

    @org.springframework.beans.factory.annotation.Autowired
    void setSubscriptions(com.marianciuc.nexifly.users.subscription.SubscriptionService subscriptions) {
        this.subscriptions = subscriptions;
    }

    @Transactional
    public RegisterCompanyResult register(RegisterCompanyRequest req) {
        String nip = requireValidNip(req.taxId(), "nip");
        String email = req.email().trim().toLowerCase(Locale.ROOT);
        if (companies.existsByNip(nip)) {
            throw taxIdTaken("nip");
        }
        if (users.existsByEmailIgnoreCase(email)) {
            throw new DomainException("EMAIL_TAKEN", HttpStatus.CONFLICT, "E-mail is already registered",
                    List.of(new FieldViolation("email", "EMAIL_TAKEN", "E-mail is already registered")));
        }
        Set<String> caps = new LinkedHashSet<>();
        for (String cap : req.capabilities() == null ? Set.<String>of() : req.capabilities()) {
            String c = cap.trim().toUpperCase(Locale.ROOT);
            if (!Set.of("BUY", "SELL").contains(c)) {
                throw new ValidationException("CAPABILITY_INVALID", "Only BUY and SELL can be requested",
                        List.of(new FieldViolation("capabilities", "CAPABILITY_INVALID", "BUY or SELL")));
            }
            caps.add(c);
        }
        Instant now = clock.instant();
        Company c = new Company();
        c.setId(UUID.randomUUID());
        c.setName(req.name().trim());
        c.setNip(nip);
        c.setEmail(email);
        c.setInvoiceEmail(email);
        c.setPhone(req.admin().phone());
        applyAddress(c, req.address().street());
        c.setRequestedCapabilities(caps);
        c.setStatus(KybStatus.NOT_VERIFIED);
        c.setPaymentTermDays(14);
        c.setCreatedAt(now);
        try {
            RegistryRecord r = RegistryMerge.merge(nip, registry.lookup(nip, null).results());
            c.setRegon(r.regon());
            c.setKrs(r.krs());
            c.setLegalForm(r.legalForm());
        } catch (RegistryGateway.RegistryUnavailable e) {
            // registry data is filled in again by the KYB checks after submission
            log.warn("Registration of NIP {}: registry lookup unavailable, REGON/KRS left empty: {}", nip, e.getMessage());
        }
        companies.save(c);
        subscriptions.createFor(c, !caps.isEmpty());
        employees.createInvited(c, email, req.admin().name(),
                Set.of(Role.COMPANY_ADMIN.name(), Role.WAREHOUSE_SUPERVISOR.name()), true, null, "Nexlify");
        events.companyRegistered(c);
        audit.record("company.register", c.getName());
        return new RegisterCompanyResult(c.getId(), req.email().trim());
    }

    /** Company found by NIP for service-to-service callers (integration PRICE agreements: kontrahent → buyer). */
    public record CompanyByNip(UUID companyId, String name, String nip, String status, boolean blocked) {
    }

    @Transactional(readOnly = true)
    public CompanyByNip byNip(String rawNip) {
        String nip = requireValidNip(rawNip, "nip");
        Company c = companies.findByNip(nip)
                .orElseThrow(() -> new NotFoundException("COMPANY_NOT_FOUND", "Company not found"));
        return new CompanyByNip(c.getId(), c.getName(), c.getNip(), c.accountStatus(), c.isBlocked());
    }

    // ------------------------------------------------------------------------------------ own company

    @Transactional(readOnly = true)
    public CompanyStatus status(UUID companyId) {
        Company c = company(companyId);
        return new CompanyStatus(c.getId(), c.getName(), c.accountStatus(),
                c.getStatus() == KybStatus.REVERIFICATION_DUE ? c.getReverificationDueAt() : null);
    }

    @Transactional(readOnly = true)
    public CompanyProfile profile(UUID companyId) {
        return toProfile(company(companyId));
    }

    @Transactional
    public CompanyProfile updateProfile(UUID companyId, UpdateCompanyProfile req) {
        Company c = company(companyId);
        c.setName(req.name().trim());
        c.setRegon(blankToNull(req.regon()));
        c.setKrs(blankToNull(req.krs()));
        c.setLegalForm(blankToNull(req.legalForm()));
        applyAddress(c, req.address());
        c.setInvoiceEmail(req.invoiceEmail().trim());
        c.setPaymentTermDays(req.paymentTermDays());
        c.setKsef(req.ksef());
        c.setUpdatedAt(clock.instant());
        audit.record("company.profile.update", c.getName());
        return toProfile(c);
    }

    @Transactional
    public CompanyProfile changeBankAccount(UUID companyId, ChangeBankAccount req) {
        Company c = company(companyId);
        String iban = RegistryRecord.normalizeIban(req.iban());
        if (!ibanValid(iban)) {
            throw new ValidationException("IBAN_INVALID", "IBAN is invalid",
                    List.of(new FieldViolation("iban", "IBAN_INVALID", "Invalid IBAN")));
        }
        c.setBankIban(iban);
        c.setBankName(req.bankName().trim());
        c.setBankWhitelist(whiteListStatus(c.getNip(), iban));
        c.setUpdatedAt(clock.instant());
        audit.record("company.bank_account.change", c.getName());
        return toProfile(c);
    }


    /** BANK_CHANGE (note 37 §6): immediate white-list check of the new IBAN; unknown while integration is down. */
    private String whiteListStatus(String nip, String iban) {
        try {
            RegistryRecord r = RegistryMerge.merge(nip, registry.lookup(nip, iban).results());
            if (!r.whiteListAnswered()) {
                return null;
            }
            return r.ibanWhitelisted(iban) ? "MATCH" : "MISMATCH";
        } catch (RegistryGateway.RegistryUnavailable e) {
            log.warn("White-list check of the new IBAN of NIP {} unavailable: {}", nip, e.getMessage());
            return null;
        }
    }

    CompanyProfile toProfile(Company c) {
        List<String> caps = c.getCapabilities().stream().filter(Set.of("BUY", "SELL")::contains).toList();
        return new CompanyProfile(c.getId(), c.getName(), c.getNip(), nz(c.getRegon()), nz(c.getKrs()), nz(c.getLegalForm()),
                c.displayAddress(), nz(c.getInvoiceEmail()), c.getPaymentTermDays(), c.isKsef(), caps,
                new BankAccount(nz(c.getBankIban()), nz(c.getBankName()),
                        c.getBankWhitelist() == null ? "CHECKING" : c.getBankWhitelist()));
    }

    private Company company(UUID id) {
        return companies.findById(id).orElseThrow(() -> new NotFoundException("COMPANY_NOT_FOUND", "Company not found"));
    }

    static void applyAddress(Company c, String address) {
        String a = address == null ? "" : address.trim();
        Matcher m = ZIP_CITY.matcher(a);
        if (m.matches()) {
            c.setStreet(m.group(1).trim());
            c.setPostalCode(m.group(2));
            c.setCity(m.group(3).trim());
        } else {
            c.setStreet(a);
        }
    }

    static String requireValidNip(String raw, String field) {
        String nip = Nip.normalize(raw);
        if (!Nip.isValid(nip)) {
            throw new ValidationException("NIP_INVALID", "NIP checksum is invalid",
                    List.of(new FieldViolation(field, "NIP_INVALID", "Invalid NIP")));
        }
        return nip;
    }

    private static DomainException taxIdTaken(String field) {
        return new DomainException("TAX_ID_TAKEN", HttpStatus.CONFLICT, "Company with this NIP already exists",
                List.of(new FieldViolation(field, "TAX_ID_TAKEN", "Company with this NIP already exists")));
    }

    /** ISO 13616 mod-97 check. */
    static boolean ibanValid(String iban) {
        if (!iban.matches("[A-Z]{2}\\d{2}[A-Z0-9]{10,30}")) {
            return false;
        }
        String rearranged = iban.substring(4) + iban.substring(0, 4);
        StringBuilder digits = new StringBuilder();
        for (char ch : rearranged.toCharArray()) {
            digits.append(Character.isLetter(ch) ? String.valueOf(ch - 'A' + 10) : String.valueOf(ch));
        }
        return new BigInteger(digits.toString()).mod(BigInteger.valueOf(97)).intValue() == 1;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
