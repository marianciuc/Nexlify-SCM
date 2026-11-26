package com.marianciuc.nexifly.users.kyb;

import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.users.kyb.KybDtos.DecisionRequest;
import com.marianciuc.nexifly.users.kyb.KybDtos.InfoRequestBody;
import com.marianciuc.nexifly.users.kyb.KybDtos.KybCase;
import com.marianciuc.nexifly.users.kyb.KybDtos.KybQueueStats;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Officer KYB queue (map §2, vault 37 §7). Read: VER, ADM, MOD (👁); decisions: VERIFICATION_OFFICER only (03 §5.1). */
@RestController
@RequestMapping("/api/v1/verification/cases")
public class VerificationCasesController {

    private static final String READ = "hasAnyRole('VERIFICATION_OFFICER','PLATFORM_ADMIN','PLATFORM_MODERATOR')";
    private static final String WRITE = "hasRole('VERIFICATION_OFFICER')";

    private final KybService kyb;

    public VerificationCasesController(KybService kyb) {
        this.kyb = kyb;
    }

    @GetMapping
    @PreAuthorize(READ)
    public List<KybCase> list() {
        return kyb.cases();
    }

    @GetMapping("/stats")
    @PreAuthorize(READ)
    public KybQueueStats stats() {
        return kyb.stats();
    }

    @GetMapping("/{caseId}")
    @PreAuthorize(READ)
    public KybCase get(@PathVariable UUID caseId) {
        return kyb.get(caseId);
    }

    @PatchMapping("/{caseId}/decision")
    @PreAuthorize(WRITE)
    public KybCase decide(@PathVariable UUID caseId, @Valid @RequestBody DecisionRequest body) {
        return kyb.decide(caseId, body);
    }

    @PostMapping("/{caseId}/info-request")
    @PreAuthorize(WRITE)
    public KybCase infoRequest(@PathVariable UUID caseId, @Valid @RequestBody InfoRequestBody body) {
        return kyb.requestInfo(caseId, body);
    }

    @PostMapping("/{caseId}/recheck")
    @PreAuthorize(WRITE)
    public KybCase recheck(@PathVariable UUID caseId) {
        return kyb.recheck(caseId);
    }
}
