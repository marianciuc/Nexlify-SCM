package com.marianciuc.nexifly.billing.ksef.web;

import com.marianciuc.nexifly.billing.ksef.KsefDtos.KsefConnectionResult;
import com.marianciuc.nexifly.billing.ksef.KsefDtos.KsefSettingsInput;
import com.marianciuc.nexifly.billing.ksef.KsefDtos.KsefSettingsView;
import com.marianciuc.nexifly.billing.ksef.KsefRoles;
import com.marianciuc.nexifly.billing.ksef.KsefSettingsService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The caller's company's KSeF settings. Lives in {@code ksef.web}: it uses {@code ksef} only. */
@RestController
@RequestMapping("/api/v1/billing/ksef/settings")
@RequiredArgsConstructor
public class KsefSettingsController {

    private final KsefSettingsService service;

    @GetMapping
    @PreAuthorize(KsefRoles.SETTINGS_READ)
    public KsefSettingsView getKsefSettings() {
        return service.get();
    }

    @PutMapping
    @PreAuthorize(KsefRoles.KSEF_ADMIN)
    public KsefSettingsView update(@RequestBody KsefSettingsInput input) {
        return service.update(input);
    }

    /** Signs in to KSeF with the company's credentials; 200 with {@code ok=false} and a code when that fails. */
    @PostMapping("/test")
    @PreAuthorize(KsefRoles.KSEF_ADMIN)
    public KsefConnectionResult test() {
        return service.test();
    }
}
