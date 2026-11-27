package com.marianciuc.nexifly.integration.registry;

import java.util.UUID;

import com.marianciuc.nexifly.integration.registry.RegistryCheckDtos.CheckAccepted;
import com.marianciuc.nexifly.integration.registry.RegistryCheckDtos.CheckRequest;
import com.marianciuc.nexifly.integration.registry.RegistryCheckDtos.CheckView;
import com.marianciuc.nexifly.integration.registry.RegistryCheckDtos.LookupRequest;
import com.marianciuc.nexifly.integration.registry.RegistryCheckDtos.LookupView;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * KYB registry ACL (note 24 §7, note 37 §7): only users (system identity {@code SYSTEM_INTERNAL}) starts checks;
 * the result travels as {@code integration-events / RegistryCheckCompleted}.
 */
@RestController
@RequestMapping("/api/v1/integration")
public class RegistryCheckController {

    private final RegistryCheckService service;

    public RegistryCheckController(RegistryCheckService service) {
        this.service = service;
    }

    @PostMapping("/registry-checks")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasRole('SYSTEM_INTERNAL')")
    public CheckAccepted request(@Valid @RequestBody CheckRequest req) {
        RegistryCheckEn c = service.request(req);
        return new CheckAccepted(c.getId(), c.getCaseId(), c.getStatus());
    }

    @GetMapping("/registry-checks/{checkId}")
    @PreAuthorize("hasAnyRole('SYSTEM_INTERNAL', 'VERIFICATION_OFFICER')")
    public CheckView get(@PathVariable UUID checkId) {
        return service.get(checkId);
    }

    /** Synchronous white list + REGON lookup (NIP autofill at registration, IBAN check on a bank-account change). */
    @PostMapping("/registry-lookups")
    @PreAuthorize("hasRole('SYSTEM_INTERNAL')")
    public LookupView lookup(@Valid @RequestBody LookupRequest req) {
        return service.lookup(req.nip(), req.iban());
    }
}
