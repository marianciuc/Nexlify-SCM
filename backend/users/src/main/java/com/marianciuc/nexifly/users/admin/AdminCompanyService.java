package com.marianciuc.nexifly.users.admin;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.users.admin.PlatformCompanyDtos.CompaniesStats;
import com.marianciuc.nexifly.users.admin.PlatformCompanyDtos.CompanyBlock;
import com.marianciuc.nexifly.users.admin.PlatformCompanyDtos.CompanyKybEvent;
import com.marianciuc.nexifly.users.admin.PlatformCompanyDtos.CompanyStaffMember;
import com.marianciuc.nexifly.users.admin.PlatformCompanyDtos.PlatformCompany;
import com.marianciuc.nexifly.users.auth.SessionStore;
import com.marianciuc.nexifly.users.domain.AppUser;
import com.marianciuc.nexifly.users.domain.Company;
import com.marianciuc.nexifly.users.domain.KybEvent;
import com.marianciuc.nexifly.users.domain.KybStatus;
import com.marianciuc.nexifly.users.domain.Repositories.AppUserRepository;
import com.marianciuc.nexifly.users.domain.Repositories.CompanyRepository;
import com.marianciuc.nexifly.users.domain.Repositories.KybEventRepository;
import com.marianciuc.nexifly.users.domain.Repositories.VerificationCaseRepository;
import com.marianciuc.nexifly.users.domain.VerificationCase;
import com.marianciuc.nexifly.users.support.AuditLog;
import com.marianciuc.nexifly.users.support.Role;
import com.marianciuc.nexifly.users.support.UserEvents;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Platform view of companies (SCR-721/722) and block/unblock (DLG-714, vault 37 §6). */
@Service
public class AdminCompanyService {

    static final Set<String> BLOCK_REASONS = Set.of("REVERIFICATION_MISSED", "FRAUD_SUSPECTED", "PAYMENT_ARREARS",
            "TERMS_VIOLATION", "OTHER");

    private final CompanyRepository companies;
    private final AppUserRepository users;
    private final KybEventRepository kybEvents;
    private final VerificationCaseRepository cases;
    private final SessionStore sessions;
    private final AuditLog audit;
    private final UserEvents events;
    private final Clock clock;

    public AdminCompanyService(CompanyRepository companies, AppUserRepository users, KybEventRepository kybEvents,
                               VerificationCaseRepository cases, SessionStore sessions, AuditLog audit, UserEvents events,
                               Clock clock) {
        this.companies = companies;
        this.users = users;
        this.kybEvents = kybEvents;
        this.cases = cases;
        this.sessions = sessions;
        this.audit = audit;
        this.events = events;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<PlatformCompany> list() {
        return tenants().stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public PlatformCompany get(UUID id) {
        return view(company(id));
    }

    @Transactional(readOnly = true)
    public CompaniesStats stats() {
        List<Company> all = tenants();
        LocalDate horizon = LocalDate.now(clock).plusDays(30);
        long sellers = all.stream().filter(c -> c.getCapabilities().contains("SELL")).count();
        long due = all.stream().filter(c -> c.getStatus() == KybStatus.REVERIFICATION_DUE
                || (c.getStatus() == KybStatus.VERIFIED && c.getReverifyAt() != null && !c.getReverifyAt().isAfter(horizon))).count();
        long blocked = all.stream().filter(Company::isBlocked).count();
        long active = all.stream().filter(c -> !c.isBlocked()
                && (c.getStatus() == KybStatus.VERIFIED || c.getStatus() == KybStatus.REVERIFICATION_DUE)).count();
        return new CompaniesStats(all.size(), sellers, due, blocked, active);
    }

    @Transactional
    public PlatformCompany block(UUID id, String reason, String note) {
        Company c = company(id);
        String r = reason.trim().toUpperCase();
        if (!BLOCK_REASONS.contains(r)) {
            throw new ValidationException("BLOCK_REASON_INVALID", "Unknown block reason " + reason);
        }
        if (c.isBlocked()) {
            throw new ConflictException("COMPANY_ALREADY_BLOCKED", "The company is already blocked");
        }
        if (c.getCapabilities().contains("PLATFORM")) {
            throw new ValidationException("COMPANY_NOT_BLOCKABLE", "The platform operator cannot be blocked");
        }
        Instant now = clock.instant();
        String actor = audit.actorName();
        c.setBlocked(true);
        c.setBlockReason(r);
        c.setBlockNote(note);
        c.setBlockedAt(now);
        c.setBlockedBy(actor);
        c.setUpdatedAt(now);
        users.findAllByCompanyIdOrderByCreatedAtAsc(id).forEach(u -> sessions.revokeAll(u.getId()));
        kybEvent(c.getId(), "BLOCKED", actor, note);
        events.companyBlocked(c, r);
        audit.record("company.block", c.getName());
        return view(c);
    }

    @Transactional
    public PlatformCompany unblock(UUID id, String note) {
        Company c = company(id);
        if (!c.isBlocked()) {
            throw new ConflictException("COMPANY_NOT_BLOCKED", "The company is not blocked");
        }
        c.setBlocked(false);
        c.setBlockReason(null);
        c.setBlockNote(null);
        c.setBlockedAt(null);
        c.setBlockedBy(null);
        c.setUpdatedAt(clock.instant());
        kybEvent(c.getId(), "UNBLOCKED", audit.actorName(), note);
        events.companyUnblocked(c);
        audit.record("company.unblock", c.getName());
        return view(c);
    }

    private PlatformCompany view(Company c) {
        List<CompanyStaffMember> staff = users.findAllByCompanyIdOrderByCreatedAtAsc(c.getId()).stream()
                .filter(u -> !AppUser.DEACTIVATED.equals(u.getStatus()))
                .map(u -> new CompanyStaffMember(u.getId(), u.fullName(), primaryRoleCode(u), u.getLastLoginAt()))
                .toList();
        List<CompanyKybEvent> history = kybEvents.findAllByCompanyIdOrderByAtDesc(c.getId()).stream()
                .map(e -> new CompanyKybEvent(e.getId(), e.getKind(), e.getAt(), e.getActor(),
                        e.getCapabilities() == null || e.getCapabilities().isEmpty() ? null : e.getCapabilities(),
                        e.getDueAt(), e.getOpen(), e.getNote()))
                .toList();
        UUID caseId = cases.findFirstByCompanyIdOrderBySubmittedAtDesc(c.getId()).map(VerificationCase::getId).orElse(null);
        CompanyBlock block = c.isBlocked() ? new CompanyBlock(c.getBlockReason(), c.getBlockNote() == null ? "" : c.getBlockNote(),
                c.getBlockedAt(), c.getBlockedBy()) : null;
        return new PlatformCompany(c.getId(), c.getName(), c.getNip(), c.getKrs(), c.getRegon(),
                c.getCity() == null ? "" : c.getCity(),
                c.getCapabilities().stream().filter(Set.of("BUY", "SELL")::contains).toList(),
                c.getStatus().name(), c.getKybTier() == null ? "LOW" : c.getKybTier().name(), c.getVerifiedAt(),
                c.getReverifyAt(), c.getBuyerTier(), c.getBuyerScore(), c.getSellerScore(), 0, 0, 0, 0, staff, history,
                caseId, block);
    }

    private static String primaryRoleCode(AppUser u) {
        if (u.isOwner()) {
            return Role.COMPANY_ADMIN.code();
        }
        return u.getRoles().stream().map(Role::parse).flatMap(java.util.Optional::stream).map(Role::code)
                .findFirst().orElse("");
    }

    private void kybEvent(UUID companyId, String kind, String actor, String note) {
        KybEvent e = new KybEvent();
        e.setId(UUID.randomUUID());
        e.setCompanyId(companyId);
        e.setKind(kind);
        e.setAt(clock.instant());
        e.setActor(actor);
        e.setNote(note);
        kybEvents.save(e);
    }

    private List<Company> tenants() {
        return companies.findAllByDeletedFalseOrderByNameAsc().stream()
                .filter(c -> !c.getCapabilities().contains("PLATFORM")).toList();
    }

    private Company company(UUID id) {
        return companies.findById(id).orElseThrow(() -> new NotFoundException("COMPANY_NOT_FOUND", "Company not found"));
    }
}
