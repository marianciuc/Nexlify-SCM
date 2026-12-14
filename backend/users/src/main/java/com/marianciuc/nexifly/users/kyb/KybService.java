package com.marianciuc.nexifly.users.kyb;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ForbiddenException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.users.config.UsersProperties;
import com.marianciuc.nexifly.users.domain.AppUser;
import com.marianciuc.nexifly.users.domain.Company;
import com.marianciuc.nexifly.users.domain.CompanyDocument;
import com.marianciuc.nexifly.users.domain.KybEvent;
import com.marianciuc.nexifly.users.domain.KybStatus;
import com.marianciuc.nexifly.users.domain.Repositories.AppUserRepository;
import com.marianciuc.nexifly.users.domain.Repositories.CompanyDocumentRepository;
import com.marianciuc.nexifly.users.domain.Repositories.CompanyRepository;
import com.marianciuc.nexifly.users.domain.Repositories.KybEventRepository;
import com.marianciuc.nexifly.users.domain.Repositories.VerificationCaseRepository;
import com.marianciuc.nexifly.users.domain.RiskTier;
import com.marianciuc.nexifly.users.domain.VerificationCase;
import com.marianciuc.nexifly.users.kyb.KybDtos.BlockingFlag;
import com.marianciuc.nexifly.users.kyb.KybDtos.CompanyDocumentDto;
import com.marianciuc.nexifly.users.kyb.KybDtos.CompanyInfoRequest;
import com.marianciuc.nexifly.users.kyb.KybDtos.CompanyRegistryResult;
import com.marianciuc.nexifly.users.kyb.KybDtos.CompanyVerification;
import com.marianciuc.nexifly.users.kyb.KybDtos.DecisionRequest;
import com.marianciuc.nexifly.users.kyb.KybDtos.InfoRequestBody;
import com.marianciuc.nexifly.users.kyb.KybDtos.KybCase;
import com.marianciuc.nexifly.users.kyb.KybDtos.KybDecision;
import com.marianciuc.nexifly.users.kyb.KybDtos.KybDocument;
import com.marianciuc.nexifly.users.kyb.KybDtos.KybInfoRequest;
import com.marianciuc.nexifly.users.kyb.KybDtos.KybQueueStats;
import com.marianciuc.nexifly.users.kyb.KybDtos.KybRegistryCheck;
import com.marianciuc.nexifly.users.kyb.KybDtos.KybRejection;
import com.marianciuc.nexifly.users.kyb.KybDtos.KybRiskFactor;
import com.marianciuc.nexifly.users.kyb.KybDtos.RegistryCheck;
import com.marianciuc.nexifly.users.kyb.KybDtos.RegistryField;
import com.marianciuc.nexifly.users.kyb.KybDtos.UploadDocumentRequest;
import com.marianciuc.nexifly.users.support.AuditLog;
import com.marianciuc.nexifly.users.support.UserEvents;
import com.marianciuc.nexifly.users.kyb.registry.RegistryApi;
import com.marianciuc.nexifly.users.kyb.registry.RegistryMerge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * KYB cases: company submission, registry checks through the integration ACL (asynchronous: request after commit,
 * results via {@code RegistryCheckCompleted}, BL-54 / ADR-030), scoring, officer decisions (vault 37, WP-31).
 */
@Service
public class KybService {

    static final Set<String> COMPANY_DOC_TYPES = Set.of("KRS_EXTRACT", "POWER_OF_ATTORNEY", "BANK_CONFIRMATION");
    static final Set<String> OFFICER_DOC_TYPES = Set.of("KRS_EXTRACT", "NIP_REGON", "POWER_OF_ATTORNEY", "BANK_CONFIRMATION");
    static final Set<String> REJECT_REASONS = Set.of("KRS_MISMATCH", "REGISTRY_INACTIVE", "DOCUMENTS_INVALID",
            "FRAUD_SUSPECTED", "OTHER");
    private static final Set<VerificationCase.Status> OPEN = EnumSet.of(VerificationCase.Status.PENDING,
            VerificationCase.Status.NEEDS_INFO, VerificationCase.Status.REVERIFICATION_DUE);

    private static final Logger log = LoggerFactory.getLogger(KybService.class);

    private final CompanyRepository companies;
    private final AppUserRepository users;
    private final VerificationCaseRepository cases;
    private final CompanyDocumentRepository documents;
    private final KybEventRepository kybEvents;
    private final RegistryCheckDispatcher dispatcher;
    private final AuditLog audit;
    private final UserEvents events;
    private final JsonMapper json;
    private final UsersProperties props;
    private final Clock clock;

    public KybService(CompanyRepository companies, AppUserRepository users, VerificationCaseRepository cases,
                      CompanyDocumentRepository documents, KybEventRepository kybEvents, RegistryCheckDispatcher dispatcher,
                      AuditLog audit, UserEvents events, JsonMapper json, UsersProperties props, Clock clock) {
        this.companies = companies;
        this.users = users;
        this.cases = cases;
        this.documents = documents;
        this.kybEvents = kybEvents;
        this.dispatcher = dispatcher;
        this.audit = audit;
        this.events = events;
        this.json = json;
        this.props = props;
        this.clock = clock;
    }

    // =========================================================================== company side

    @Transactional(readOnly = true)
    public CompanyVerification companyVerification(UUID companyId) {
        Company c = company(companyId);
        Optional<VerificationCase> latest = cases.findFirstByCompanyIdOrderBySubmittedAtDesc(companyId);
        List<RegistryCheck> checks = latest.map(this::registries).orElse(List.of());
        Map<String, CompanyDocument> docs = docsByType(companyId);
        Set<String> flags = latest.map(this::flagCodes).orElse(Set.of());
        List<CompanyDocumentDto> docDtos = new ArrayList<>();
        for (String type : List.of("KRS_EXTRACT", "POWER_OF_ATTORNEY", "BANK_CONFIRMATION")) {
            CompanyDocument d = docs.get(type);
            if (d != null) {
                docDtos.add(new CompanyDocumentDto(type, d.getStatus(), d.getFileName(), d.getSizeBytes(), d.getAddedAt(),
                        d.getNote(), d.getMime(), d.getSha256()));
            } else {
                boolean required = ("POWER_OF_ATTORNEY".equals(type) && flags.contains("NOT_REPRESENTATIVE"))
                        || ("BANK_CONFIRMATION".equals(type) && flags.contains("IBAN_NOT_WHITELISTED"));
                docDtos.add(new CompanyDocumentDto(type, required ? "MISSING" : "OPTIONAL", null, null, null, null, null,
                        null));
            }
        }
        CompanyInfoRequest info = latest.filter(v -> v.getStatus() == VerificationCase.Status.NEEDS_INFO)
                .map(v -> new CompanyInfoRequest(v.getInfoMessage(), v.getInfoDueAt())).orElse(null);
        return new CompanyVerification(c.accountStatus(),
                latest.map(VerificationCase::getSubmittedAt).orElse(null),
                c.getStatus() == KybStatus.VERIFIED || c.getStatus() == KybStatus.REVERIFICATION_DUE ? c.getReverifyAt() : null,
                c.getStatus() == KybStatus.REVERIFICATION_DUE ? c.getReverificationDueAt() : null,
                c.getStatus() == KybStatus.REJECTED ? c.getRejectionReason() : null,
                info,
                checks.stream().map(r -> new CompanyRegistryResult(r.registry(), r.state(), r.status(), r.fieldKey(),
                        r.value(), r.mono(), r.checkedAt())).toList(),
                docDtos, submittableCapabilities(c));
    }

    /**
     * Legacy JSON (metadata-only) upload. Documents are stored with their bytes since V12 (vault 37 §3.1), so the
     * JSON body is refused with 415; the file goes as {@code multipart/form-data} to the same path
     * ({@link KybDocumentsController}, {@link KybDocumentService#upload}).
     */
    public CompanyVerification uploadDocument(UUID companyId, UploadDocumentRequest req) {
        throw new DomainException("DOCUMENT_MULTIPART_REQUIRED", HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                "Upload the document as multipart/form-data with parts 'type' and 'file'");
    }

    @Transactional
    public CompanyVerification submit(UUID companyId) {
        return submit(companyId, null);
    }

    /**
     * Submits the company for verification. {@code capabilities} (optional, WS-0): {@code [BUY]} or
     * {@code [BUY, SELL]} replaces the company's requested capabilities for this submission (a warehouse-only company
     * that switched MARKET on chooses them here); requesting any needs the MARKET module (402 MODULE_NOT_ENABLED).
     * {@code null} = the stored requested capabilities (former behaviour).
     */
    @Transactional
    public CompanyVerification submit(UUID companyId, java.util.Collection<String> capabilities) {
        Company c = company(companyId);
        if (c.isBlocked()) {
            throw new ForbiddenException("COMPANY_BLOCKED", "A blocked company cannot submit a verification");
        }
        Set<String> provided = capabilities == null ? null : requestedCapabilities(capabilities);
        if (provided != null) {
            if (!subscriptions.marketEnabled(companyId)) {
                throw com.marianciuc.nexifly.commons.plan.PlanErrors.moduleNotEnabled(
                        com.marianciuc.nexifly.commons.plan.PlanModule.MARKET);
            }
            c.setRequestedCapabilities(new LinkedHashSet<>(provided));
        }
        Optional<VerificationCase> latest = cases.findFirstByCompanyIdOrderBySubmittedAtDesc(companyId);
        VerificationCase vc;
        Instant now = clock.instant();
        boolean resubmission = false;
        if (latest.isPresent() && latest.get().getStatus() == VerificationCase.Status.NEEDS_INFO) {
            vc = latest.get();
            resubmission = true;
            vc.setStatus(c.getStatus() == KybStatus.REVERIFICATION_DUE
                    ? VerificationCase.Status.REVERIFICATION_DUE : VerificationCase.Status.PENDING);
            vc.setInfoDocuments(null);
            vc.setInfoMessage(null);
            vc.setInfoDueAt(null);
            if (provided != null) {
                vc.setRequestedCapabilities(new LinkedHashSet<>(provided));
            }
        } else if (c.getStatus() == KybStatus.PENDING) {
            throw new ConflictException("VERIFICATION_ALREADY_SUBMITTED", "The verification is already in progress");
        } else if (c.getStatus() == KybStatus.VERIFIED) {
            throw new ConflictException("COMPANY_ALREADY_VERIFIED", "The company is already verified");
        } else {
            boolean reverification = c.getStatus() == KybStatus.REVERIFICATION_DUE;
            vc = new VerificationCase();
            vc.setId(UUID.randomUUID());
            vc.setCompanyId(companyId);
            vc.setType(reverification ? "REVERIFICATION" : "INITIAL");
            vc.setStatus(reverification ? VerificationCase.Status.REVERIFICATION_DUE : VerificationCase.Status.PENDING);
            Set<String> requested = new LinkedHashSet<>(c.getRequestedCapabilities());
            requested.retainAll(Set.of("BUY", "SELL"));
            if (requested.isEmpty()) {
                requested.addAll(c.getCapabilities().stream().filter(Set.of("BUY", "SELL")::contains).toList());
            }
            if (requested.isEmpty()) {
                throw new ValidationException("KYB_CAPABILITIES_INVALID",
                        "Request BUY or SELL before submitting the company for verification");
            }
            vc.setRequestedCapabilities(requested);
        }
        vc.setSubmittedAt(now);
        vc.setSlaDueAt(now.plus(props.kybSla()));
        vc.setApplicantEmail(TenantContext.current().flatMap(u -> users.findById(u.userId())).map(AppUser::getEmail)
                .orElse(c.getEmail()));
        startChecks(c, vc, resubmission);
        cases.save(vc);
        documents.findAllByCompanyId(companyId).forEach(d -> d.setCaseId(vc.getId()));
        if (c.getStatus() != KybStatus.REVERIFICATION_DUE) {
            c.setStatus(KybStatus.PENDING);
        }
        c.setRejectionReason(null);
        c.setUpdatedAt(now);
        event(companyId, "SUBMITTED", audit.actorName(), vc.getRequestedCapabilities(), null, null, null);
        audit.record("kyb.case.submit", c.getName());
        return companyVerification(companyId);
    }

    // =========================================================================== officer side

    @Transactional(readOnly = true)
    public List<KybCase> cases() {
        List<VerificationCase> all = cases.findAllByOrderBySubmittedAtDesc();
        Map<UUID, Company> byId = companies.findAllById(all.stream().map(VerificationCase::getCompanyId).toList())
                .stream().collect(Collectors.toMap(Company::getId, Function.identity()));
        return all.stream().map(v -> view(v, byId.get(v.getCompanyId()))).toList();
    }

    @Transactional(readOnly = true)
    public KybCase get(UUID caseId) {
        VerificationCase v = kybCase(caseId);
        return view(v, company(v.getCompanyId()));
    }

    @Transactional(readOnly = true)
    public KybQueueStats stats() {
        Instant now = clock.instant();
        List<VerificationCase> all = cases.findAll();
        long pending = all.stream().filter(VerificationCase::isOpen).count();
        long urgent = all.stream().filter(VerificationCase::isOpen)
                .filter(v -> Duration.between(now, v.getSlaDueAt()).toHours() < 6).count();
        Instant d7 = now.minus(Duration.ofDays(7));
        Instant d14 = now.minus(Duration.ofDays(14));
        long verified7 = count(all, VerificationCase.Status.VERIFIED, d7, now);
        long verifiedPrev = count(all, VerificationCase.Status.VERIFIED, d14, d7);
        long rejected7 = count(all, VerificationCase.Status.REJECTED, d7, now);
        long rejectedPrev = count(all, VerificationCase.Status.REJECTED, d14, d7);
        List<Long> minutes = all.stream().filter(v -> v.getDecidedAt() != null && v.getDecidedAt().isAfter(now.minus(Duration.ofDays(30))))
                .map(v -> Duration.between(v.getSubmittedAt(), v.getDecidedAt()).toMinutes()).sorted().toList();
        long median = minutes.isEmpty() ? 0 : minutes.get(minutes.size() / 2);
        double verifiedDelta = verifiedPrev == 0 ? 0 : Math.round((verified7 - verifiedPrev) * 1000.0 / verifiedPrev) / 10.0;
        return new KybQueueStats(pending, urgent, verified7, verifiedDelta, rejected7, rejected7 - rejectedPrev, median, 0);
    }

    @Transactional
    public KybCase decide(UUID caseId, DecisionRequest req) {
        VerificationCase v = kybCase(caseId);
        Company c = company(v.getCompanyId());
        requireOpen(v);
        requireNotOwnCompany(c);
        Instant now = clock.instant();
        String actor = audit.actorName();
        switch (req.decision().toUpperCase()) {
            case "APPROVE" -> {
                if (v.checksRunning()) {
                    throw new ConflictException("KYB_CHECKS_RUNNING", "Registry checks are still running");
                }
                if (v.getBlockingFlagCode() != null) {
                    throw new ValidationException("KYB_BLOCKING_FLAG", "Blocking flag " + v.getBlockingFlagCode()
                            + " must be resolved before approval");
                }
                Set<String> caps = req.capabilities() == null ? Set.of() : new LinkedHashSet<>(req.capabilities());
                if (caps.isEmpty() || !Set.of("BUY", "SELL").containsAll(caps)) {
                    throw new ValidationException("KYB_CAPABILITIES_INVALID", "capabilities must be a non-empty subset of BUY, SELL");
                }
                if (caps.contains("SELL") && !ibanWhitelisted(v, c)) {
                    throw new ValidationException("IBAN_NOT_WHITELISTED_FOR_SELL",
                            "SELL requires a bank account on the VAT white list");
                }
                RiskTier tier = parseTier(req.tier()).orElse(v.getKybTier());
                if (tier == RiskTier.HIGH && (req.comment() == null || req.comment().isBlank())) {
                    throw new ValidationException("KYB_COMMENT_REQUIRED", "Approving a HIGH tier case requires a comment");
                }
                LocalDate reverifyAt = req.reverifyAt() != null ? req.reverifyAt() : LocalDate.now(clock).plusMonths(12);
                v.setStatus(VerificationCase.Status.VERIFIED);
                v.setDecisionCapabilities(caps);
                v.setDecisionTier(tier);
                v.setDecisionReverifyAt(reverifyAt);
                v.setDecisionNote(req.comment());
                Set<String> companyCaps = new LinkedHashSet<>(c.getCapabilities());
                companyCaps.removeIf(Set.of("BUY", "SELL")::contains);
                companyCaps.addAll(caps);
                c.setCapabilities(companyCaps);
                c.setStatus(KybStatus.VERIFIED);
                c.setKybTier(tier);
                c.setVerifiedAt(now);
                c.setReverifyAt(reverifyAt);
                c.setReverificationDueAt(null);
                c.setRejectionReason(null);
                documents.findAllByCompanyId(c.getId()).stream().filter(d -> "UPLOADED".equals(d.getStatus()))
                        .forEach(d -> d.setStatus("ACCEPTED"));
                kybEvents.findAllByCompanyIdOrderByAtDesc(c.getId()).stream()
                        .filter(e -> Boolean.TRUE.equals(e.getOpen())).forEach(e -> e.setOpen(false));
                event(c.getId(), "VERIFIED", actor, caps, null, null, req.comment());
                events.companyVerified(c, now, reverifyAt);
                audit.record("kyb.case.approve", c.getName());
            }
            case "REJECT" -> {
                String reason = req.reason() == null ? "OTHER" : req.reason().toUpperCase();
                if (!REJECT_REASONS.contains(reason)) {
                    throw new ValidationException("KYB_REJECT_REASON_INVALID", "Unknown rejection reason " + req.reason());
                }
                v.setStatus(VerificationCase.Status.REJECTED);
                v.setRejectionReason(reason);
                v.setRejectionMessage(req.comment());
                c.setStatus(KybStatus.REJECTED);
                c.setRejectionReason(req.comment() != null && !req.comment().isBlank() ? req.comment() : reason);
                event(c.getId(), "REJECTED", actor, null, null, null, req.comment());
                audit.record("kyb.case.reject", c.getName());
            }
            default -> throw new ValidationException("KYB_DECISION_INVALID", "decision must be APPROVE or REJECT");
        }
        v.setDecidedAt(now);
        v.setDecidedBy(TenantContext.current().map(CurrentUser::userId).orElse(null));
        c.setUpdatedAt(now);
        return view(v, c);
    }

    @Transactional
    public KybCase requestInfo(UUID caseId, InfoRequestBody body) {
        VerificationCase v = kybCase(caseId);
        Company c = company(v.getCompanyId());
        requireOpen(v);
        requireNotOwnCompany(c);
        if (!OFFICER_DOC_TYPES.containsAll(body.documents())) {
            // 415 like the upload (note 37 §7): one status per code
            throw new DomainException("DOCUMENT_TYPE_NOT_ALLOWED", HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unknown document type");
        }
        v.setStatus(VerificationCase.Status.NEEDS_INFO);
        v.setInfoDocuments(new LinkedHashSet<>(body.documents()));
        v.setInfoMessage(body.message());
        v.setInfoDueAt(clock.instant().plus(Duration.ofDays(body.dueInDays())));
        audit.record("kyb.case.info_request", c.getName());
        return view(v, c);
    }

    @Transactional
    public KybCase recheck(UUID caseId) {
        VerificationCase v = kybCase(caseId);
        Company c = company(v.getCompanyId());
        requireOpen(v);
        startChecks(c, v, true);
        audit.record("kyb.case.recheck", c.getName());
        return view(v, c);
    }

    // =========================================================================== registry checks (integration ACL)

    private static final List<String> REGISTRY_CARDS = List.of("VAT_WHITELIST", "REGON", "KRS", "VIES");

    /**
     * Marks the case's checks RUNNING and asks integration after commit. A first run shows every registry as
     * Pending; a rerun keeps the answered registries visible and re-asks the unavailable ones (note 37 §4).
     */
    public void startChecks(Company c, VerificationCase v, boolean rerun) {
        Instant now = clock.instant();
        List<RegistryCheck> current = registries(v);
        List<RegistryCheck> shown = new ArrayList<>();
        for (String name : REGISTRY_CARDS) {
            RegistryCheck old = current.stream().filter(r -> name.equals(r.registry())).findFirst().orElse(null);
            boolean keep = rerun && old != null && !"Unavailable".equals(old.state()) && !"Pending".equals(old.state());
            shown.add(keep ? old : new RegistryCheck(name, "Pending", "sprawdzanie", List.of(), now,
                    old == null ? null : old.fieldKey(), "—", false));
        }
        v.setRegistriesJson(json.writeValueAsString(shown));
        v.setChecksStatus("RUNNING");
        v.setChecksRerun(rerun || v.getRegistryCheckId() != null);
        v.setChecksRequestedAt(now);
        v.setChecksDispatchedAt(null);
        dispatcher.dispatchAfterCommit(v.getId());
    }

    /**
     * {@code RegistryCheckCompleted} for a verification case: merge, score, store, emit
     * {@code CompanyVerificationChecked}. Stale answers (older than the last applied one) are ignored.
     *
     * @return false when the event does not belong to a case or was already superseded
     */
    @Transactional
    public boolean applyRegistryResults(RegistryApi.CheckCompleted e) {
        VerificationCase v = cases.findById(e.caseId()).orElse(null);
        if (v == null) {
            return false;
        }
        Instant completedAt = e.completedAt() == null ? clock.instant() : e.completedAt();
        if (v.getChecksCompletedAt() != null && !completedAt.isAfter(v.getChecksCompletedAt()) && !v.checksRunning()) {
            log.info("KYB case {}: registry result of check {} at {} is not newer than the applied one, ignored",
                    v.getId(), e.checkId(), completedAt);
            return false;
        }
        Company c = company(v.getCompanyId());
        RegistryRecord r = RegistryMerge.merge(c.getNip(), e.results() == null ? List.of() : e.results());
        score(c, v, r, completedAt);
        v.setChecksStatus(r.unavailableRegistries().isEmpty() ? "COMPLETED" : "PARTIAL");
        v.setChecksCompletedAt(completedAt);
        v.setRegistryCheckId(e.checkId());
        v.setRegistryMode(RegistryMerge.mode(e));
        v.setRegistryRecordJson(json.writeValueAsString(r));
        if (v.getStatus() == VerificationCase.Status.VERIFIED && v.getDecisionTier() == null) {
            v.setDecisionTier(v.getKybTier());
        }
        events.verificationChecked(c, v.getId(), v.getType(), v.getKybPoints(), v.getKybTier().name(),
                List.copyOf(flagCodes(v)), v.getChecksStatus());
        log.info("KYB case {} ({}): registry check {} from integration applied, mode {}, {} → {} points, tier {}{}",
                v.getId(), c.getName(), e.checkId(), v.getRegistryMode(), v.getChecksStatus(), v.getKybPoints(),
                v.getKybTier(), r.unavailableRegistries().isEmpty() ? "" : ", unavailable " + r.unavailableRegistries());
        return true;
    }

    /** Stored registry record of a case, if it was scored through integration. */
    public Optional<RegistryRecord> registryRecord(VerificationCase v) {
        return v.getRegistryRecordJson() == null ? Optional.empty()
                : Optional.of(json.readValue(v.getRegistryRecordJson(), RegistryRecord.class));
    }

    /** White-list status of the company's current IBAN: from the case's registry record, else the company flag. */
    boolean ibanWhitelisted(VerificationCase v, Company c) {
        return registryRecord(v).filter(RegistryRecord::whiteListAnswered).map(r -> r.ibanWhitelisted(c.getBankIban()))
                .orElse("MATCH".equals(c.getBankWhitelist()));
    }

    // =========================================================================== internals

    void score(Company c, VerificationCase v, RegistryRecord r, Instant now) {
        Map<String, CompanyDocument> docs = docsByType(c.getId());
        CompanyDocument poa = docs.get("POWER_OF_ATTORNEY");
        String applicantName = v.getApplicantEmail() == null ? null
                : users.findByEmailIgnoreCase(v.getApplicantEmail()).map(AppUser::fullName).orElse(null);
        KybScoring.Result result = KybScoring.score(r, new KybScoring.Input(c.getName(), c.getPostalCode(),
                v.getRequestedCapabilities(), c.getBankIban(), c.isEuTrade(), applicantName,
                poa != null && !"REJECTED".equals(poa.getStatus()), LocalDate.now(clock)));
        boolean ibanOk = r.ibanWhitelisted(c.getBankIban());
        List<RegistryCheck> checks = new ArrayList<>();
        boolean vatOk = "Czynny".equalsIgnoreCase(r.statusVat());
        String statusVat = r.statusVat() == null ? "—" : r.statusVat();
        checks.add(check(r, "VAT_WHITELIST", vatOk && (c.getBankIban() == null || ibanOk) ? "OK" : "Mismatch",
                statusVat.toLowerCase(), List.of(
                        new RegistryField("statusVat", statusVat, null, vatOk ? null : true),
                        new RegistryField("account", mask(c.getBankIban()), true, ibanOk ? null : true)),
                now, "account", mask(c.getBankIban()), true));
        checks.add(check(r, "REGON", r.active() ? "OK" : "Mismatch", r.active() ? "aktywny" : "wykreślony", List.of(
                new RegistryField("status", r.active() ? "Aktywny" : "Wykreślony", null, r.active() ? null : true),
                new RegistryField("pkd", r.pkd() == null ? "—" : r.pkd(), true, null)), now, "pkd", r.pkd(), true));
        boolean krsOk = r.flags().isEmpty() && r.active();
        checks.add(check(r, "KRS", krsOk ? "OK" : "Mismatch", krsOk ? "aktywna" : "w likwidacji", List.of(
                new RegistryField("legalForm", r.legalForm() == null ? "—" : r.legalForm(), null, null),
                new RegistryField("representation", String.join(", ", r.representatives()), null,
                        result.flagCodes().contains("NOT_REPRESENTATIVE") ? true : null)), now, "number", r.krs(), true));
        checks.add(check(r, "VIES", r.viesValid() ? "OK" : "Mismatch", r.viesValid() ? "ważny" : "nieważny", List.of(
                new RegistryField("vatEu", "PL" + c.getNip(), true, null),
                new RegistryField("validity", r.viesValid() ? "Ważny" : "Nieważny", null, r.viesValid() ? null : true)),
                now, "vatEu", "PL" + c.getNip(), true));
        v.setRegistriesJson(json.writeValueAsString(checks));
        v.setRiskFactorsJson(json.writeValueAsString(result.factors()));
        v.setKybPoints(result.points());
        v.setKybTier(result.tier());
        v.setRepresentatives(String.join("|", r.representatives()));
        v.setBlockingFlagCode(result.blockingFlag() == null ? null : result.blockingFlag().code());
        v.setBlockingFlagDetail(result.blockingFlag() == null ? null : result.blockingFlag().label());
        if (c.getRegon() == null) {
            c.setRegon(r.regon());
        }
        if (c.getKrs() == null) {
            c.setKrs(r.krs());
        }
        if (c.getLegalForm() == null) {
            c.setLegalForm(r.legalForm());
        }
    }

    private RegistryCheck check(RegistryRecord r, String registryName, String state, String status,
                                List<RegistryField> fields, Instant at, String fieldKey, String value, boolean mono) {
        if (r.unavailableRegistries().contains(registryName)) {
            return new RegistryCheck(registryName, "Unavailable", "niedostępny", List.of(), at, fieldKey, "—", false);
        }
        return new RegistryCheck(registryName, state, status, fields, at, fieldKey, value == null ? "—" : value, mono);
    }

    KybCase view(VerificationCase v, Company c) {
        Map<String, CompanyDocument> docs = docsByType(v.getCompanyId());
        Set<String> flags = flagCodes(v);
        List<KybDocument> docViews = new ArrayList<>();
        docViews.add(new KybDocument("auto-krs", "KRS_EXTRACT", "done", null, "Pobrano automatycznie z KRS", null, null));
        docViews.add(new KybDocument("auto-regon", "NIP_REGON", "done", null, "Pobrano automatycznie z GUS REGON", null,
                null));
        for (String type : List.of("POWER_OF_ATTORNEY", "BANK_CONFIRMATION")) {
            CompanyDocument d = docs.get(type);
            boolean needed = ("POWER_OF_ATTORNEY".equals(type) && flags.contains("NOT_REPRESENTATIVE"))
                    || ("BANK_CONFIRMATION".equals(type) && flags.contains("IBAN_NOT_WHITELISTED"));
            if (d != null) {
                docViews.add(new KybDocument(d.getId().toString(), type,
                        "REJECTED".equals(d.getStatus()) ? "rejected" : "done", d.getFileName(), d.getNote(), d.getMime(),
                        d.getSizeBytes()));
            } else if (needed) {
                docViews.add(new KybDocument("missing-" + type.toLowerCase(), type, "missing", null, null, null, null));
            }
        }
        List<KybRiskFactor> factors = json.readValue(v.getRiskFactorsJson(), new TypeReference<List<KybRiskFactor>>() {
        });
        return new KybCase(v.getId(), v.getCompanyId(), c == null ? "" : c.getName(), c == null ? "" : c.displayShortName(),
                c == null ? "" : c.getNip(), v.getRequestedCapabilities(), v.getType(), v.getStatus().name(),
                v.getSubmittedAt(), v.getSlaDueAt(), c == null || c.getBankIban() == null ? "" : c.getBankIban(),
                c != null && ibanWhitelisted(v, c),
                v.getRepresentatives().isBlank() ? List.of() : Arrays.asList(v.getRepresentatives().split("\\|")),
                registries(v).stream().map(r -> new KybRegistryCheck(r.registry(), r.state(), r.fields(), r.checkedAt())).toList(),
                docViews, factors,
                v.getBlockingFlagCode() == null ? null : new BlockingFlag(v.getBlockingFlagCode(), v.getBlockingFlagDetail()),
                v.getStatus() == VerificationCase.Status.VERIFIED ? new KybDecision(v.getDecisionCapabilities(),
                        v.getDecisionTier() == null ? null : v.getDecisionTier().name(), v.getDecisionReverifyAt(),
                        v.getDecisionNote(), v.getDecidedAt()) : null,
                v.getStatus() == VerificationCase.Status.REJECTED ? new KybRejection(v.getRejectionReason(),
                        v.getRejectionMessage() == null ? "" : v.getRejectionMessage(), v.getDecidedAt()) : null,
                v.getStatus() == VerificationCase.Status.NEEDS_INFO ? new KybInfoRequest(v.getInfoDocuments(),
                        v.getInfoMessage(), v.getInfoDueAt()) : null);
    }

    List<RegistryCheck> registries(VerificationCase v) {
        return json.readValue(v.getRegistriesJson(), new TypeReference<List<RegistryCheck>>() {
        });
    }

    private Set<String> flagCodes(VerificationCase v) {
        return json.readValue(v.getRiskFactorsJson(), new TypeReference<List<KybRiskFactor>>() {
        }).stream().filter(f -> f.points() > 0).map(KybRiskFactor::code).collect(Collectors.toSet());
    }

    private Map<String, CompanyDocument> docsByType(UUID companyId) {
        return documents.findAllByCompanyId(companyId).stream()
                .collect(Collectors.toMap(CompanyDocument::getType, Function.identity(), (a, b) -> a));
    }

    private void event(UUID companyId, String kind, String actor, Set<String> caps, Instant dueAt, Boolean open, String note) {
        KybEvent e = new KybEvent();
        e.setId(UUID.randomUUID());
        e.setCompanyId(companyId);
        e.setKind(kind);
        e.setAt(clock.instant());
        e.setActor(actor);
        e.setCapabilities(caps);
        e.setDueAt(dueAt);
        e.setOpen(open);
        e.setNote(note);
        kybEvents.save(e);
    }

    private static long count(List<VerificationCase> all, VerificationCase.Status s, Instant from, Instant to) {
        return all.stream().filter(v -> v.getStatus() == s && v.getDecidedAt() != null
                && v.getDecidedAt().isAfter(from) && !v.getDecidedAt().isAfter(to)).count();
    }

    private void requireOpen(VerificationCase v) {
        if (!OPEN.contains(v.getStatus())) {
            throw new ConflictException("KYB_CASE_CLOSED", "The case is already decided");
        }
    }

    /** SoD (vault 37 §10): an officer never decides on the company he works for. */
    private void requireNotOwnCompany(Company c) {
        TenantContext.current().map(CurrentUser::companyId).filter(c.getId()::equals).ifPresent(x -> {
            throw new ForbiddenException("SOD_CONFLICT", "Officers cannot decide on their own company");
        });
    }

    private static Optional<RiskTier> parseTier(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(RiskTier.valueOf(raw.trim().toUpperCase()));
        } catch (IllegalArgumentException e) {
            throw new ValidationException("KYB_TIER_INVALID", "tier must be LOW, MEDIUM or HIGH");
        }
    }

    private Company company(UUID id) {
        return companies.findById(id).orElseThrow(() -> new NotFoundException("COMPANY_NOT_FOUND", "Company not found"));
    }

    private VerificationCase kybCase(UUID id) {
        return cases.findById(id).orElseThrow(() -> new NotFoundException("KYB_CASE_NOT_FOUND", "Verification case not found"));
    }

    static String mask(String iban) {
        if (iban == null || iban.isBlank()) {
            return "—";
        }
        String n = RegistryRecord.normalizeIban(iban);
        return n.length() <= 8 ? n : n.substring(0, 4) + " … " + n.substring(n.length() - 4);
    }

    // =========================================================================== WS-0: capabilities at submission

    private com.marianciuc.nexifly.users.subscription.SubscriptionService subscriptions;

    @org.springframework.beans.factory.annotation.Autowired
    void setSubscriptions(com.marianciuc.nexifly.users.subscription.SubscriptionService subscriptions) {
        this.subscriptions = subscriptions;
    }

    /**
     * Capabilities chosen at submission, normalised like at registration (trimmed, upper case, BUY / SELL only);
     * allowed: {@code [BUY]} or {@code [BUY, SELL]} — empty or SELL without BUY → 422 KYB_CAPABILITIES_INVALID.
     */
    static Set<String> requestedCapabilities(java.util.Collection<String> raw) {
        Set<String> caps = new LinkedHashSet<>();
        for (String cap : raw) {
            String c = cap == null ? "" : cap.trim().toUpperCase(java.util.Locale.ROOT);
            if (!Set.of("BUY", "SELL").contains(c)) {
                throw new ValidationException("KYB_CAPABILITIES_INVALID", "capabilities must be [BUY] or [BUY, SELL]");
            }
            caps.add(c);
        }
        if (!caps.contains("BUY")) {
            throw new ValidationException("KYB_CAPABILITIES_INVALID", "capabilities must be [BUY] or [BUY, SELL]");
        }
        return caps;
    }

    /**
     * What a submission without a {@code capabilities} body would request: the requested BUY/SELL, else the granted
     * ones (same rule as {@link #submit}). Empty = the company must choose them in the submission (WS-0).
     */
    private static List<String> submittableCapabilities(Company c) {
        Set<String> requested = new LinkedHashSet<>(c.getRequestedCapabilities());
        requested.retainAll(Set.of("BUY", "SELL"));
        if (requested.isEmpty()) {
            requested.addAll(c.getCapabilities().stream().filter(Set.of("BUY", "SELL")::contains).toList());
        }
        return List.copyOf(requested);
    }
}
