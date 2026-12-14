package com.marianciuc.nexifly.billing.direct.web;

import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.InvoiceSettingsInput;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.InvoiceSettingsView;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceRoles;
import com.marianciuc.nexifly.billing.direct.InvoiceSettingsService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The caller's company's invoice settings (default payment method, VAT-exemption basis). Lives in {@code direct.web}
 * for the same reason as the direct-invoice controller.
 */
@RestController
@RequestMapping("/api/v1/billing/invoice-settings")
@RequiredArgsConstructor
public class InvoiceSettingsController {

    private final InvoiceSettingsService service;

    @GetMapping
    @PreAuthorize(DirectInvoiceRoles.ISSUE)
    public InvoiceSettingsView getInvoiceSettings() {
        return service.get();
    }

    @PutMapping
    @PreAuthorize(DirectInvoiceRoles.SETTINGS_WRITE)
    public InvoiceSettingsView putInvoiceSettings(@RequestBody InvoiceSettingsInput input) {
        return service.put(input);
    }
}
