package com.marianciuc.nexifly.billing.direct;

import java.util.Locale;
import java.util.UUID;
import java.time.Clock;

import com.marianciuc.nexifly.billing.company.CompanyData;
import com.marianciuc.nexifly.billing.company.CompanyDirectory;
import com.marianciuc.nexifly.billing.company.CompanyProfile;
import com.marianciuc.nexifly.billing.company.CompanyProfileUnavailableException;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.InvoiceSettingsInput;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.InvoiceSettingsView;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.Party;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A company's invoice settings: default payment method and VAT-exemption basis. A company without a row has the
 * defaults (PRZELEW, no exemption); reading never writes one. Writing is guarded by {@code version}: a stale one → the
 * commons advice answers 409 {@code CONCURRENT_UPDATE}.
 */
@Service
@RequiredArgsConstructor
public class InvoiceSettingsService {

    private final InvoiceSettingsRepository repository;
    private final CompanyDirectory companies;
    private final Clock clock;

    /** What the issue path needs: the company's default method and exemption basis (both null without one). */
    record Effective(String paymentMethod, String exemptionKind, String exemptionText) {

        boolean hasExemption() {
            return exemptionKind != null && exemptionText != null;
        }
    }

    Effective effective(UUID company) {
        return repository.findById(company)
                .map(s -> new Effective(s.getDefaultPaymentMethod(), s.getExemptionBasisKind(), s.getExemptionBasisText()))
                .orElseGet(() -> new Effective(InvoiceSettings.DEFAULT_PAYMENT_METHOD, null, null));
    }

    @Transactional
    public InvoiceSettingsView get() {
        UUID company = TenantContext.requireCompanyId();
        InvoiceSettings row = repository.findById(company).orElse(null);
        return view(company, row == null ? new InvoiceSettings(company) : row);
    }

    @Transactional
    public InvoiceSettingsView put(InvoiceSettingsInput in) {
        CurrentUser user = TenantContext.require();
        UUID company = TenantContext.requireCompanyId();
        if (in == null) {
            throw DirectInvoiceErrors.settingsInvalid("The settings are missing");
        }
        String method = InvoiceSettings.normalizeMethod(in.defaultPaymentMethod());
        if (method == null) {
            method = InvoiceSettings.DEFAULT_PAYMENT_METHOD;
        } else if (!InvoiceSettings.PAYMENT_METHODS.contains(method)) {
            throw DirectInvoiceErrors.settingsInvalid("Payment method " + in.defaultPaymentMethod()
                    + " is not one of PRZELEW, GOTOWKA, KARTA");
        }
        String kind = in.exemptionBasisKind() == null || in.exemptionBasisKind().isBlank() ? null
                : in.exemptionBasisKind().trim().toUpperCase(Locale.ROOT);
        String text = in.exemptionBasisText() == null || in.exemptionBasisText().isBlank() ? null
                : in.exemptionBasisText().trim();
        if (kind != null && !InvoiceSettings.EXEMPTION_KINDS.contains(kind)) {
            throw DirectInvoiceErrors.settingsInvalid("Exemption basis kind " + in.exemptionBasisKind()
                    + " is not one of USTAWA, DYREKTYWA, INNA");
        }
        if ((kind == null) != (text == null)) {
            throw DirectInvoiceErrors.settingsInvalid("The exemption basis needs both its kind and its text");
        }
        if (text != null && text.length() > InvoiceSettings.EXEMPTION_TEXT_MAX) {
            throw DirectInvoiceErrors.settingsInvalid("The exemption basis text is too long (at most "
                    + InvoiceSettings.EXEMPTION_TEXT_MAX + " characters)");
        }

        InvoiceSettings row = repository.findById(company).orElse(null);
        long current = row == null ? 0 : row.getVersion();
        if (in.version() != null && in.version() != current) {
            throw new ObjectOptimisticLockingFailureException(InvoiceSettings.class, company);
        }
        boolean created = row == null;
        if (created) {
            row = new InvoiceSettings(company);
        }
        row.setDefaultPaymentMethod(method);
        row.setExemptionBasisKind(kind);
        row.setExemptionBasisText(text);
        row.setUpdatedAt(clock.instant());
        row.setUpdatedBy(user.userId() == null ? null : user.userId().toString());
        InvoiceSettings saved;
        try {
            saved = repository.saveAndFlush(row);
        } catch (DataIntegrityViolationException e) {
            if (!created) {
                throw e;
            }
            // another first write won the race for the primary key: the same answer as a stale version
            throw new ObjectOptimisticLockingFailureException(InvoiceSettings.class, company);
        }
        return view(company, saved);
    }

    private InvoiceSettingsView view(UUID company, InvoiceSettings s) {
        CompanyProfile profile = profile(company);
        return new InvoiceSettingsView(s.getDefaultPaymentMethod(), s.getExemptionBasisKind(), s.getExemptionBasisText(),
                profile == null || profile.getIban() == null || profile.getIban().isBlank() ? null : profile.getIban(),
                profile == null ? null : seller(profile), s.getVersion());
    }

    /** The seller's requisites as they would print; null when users is down and there is no snapshot. */
    private CompanyProfile profile(UUID company) {
        try {
            return companies.resolve(new CompanyData(company, null, null, null, null));
        } catch (CompanyProfileUnavailableException e) {
            return null;
        }
    }

    static Party seller(CompanyProfile p) {
        String street = p.getStreet() != null ? p.getStreet() : blankToNull(p.getAddress());
        return new Party(p.getName(), blankToNull(p.getNip()), street, p.getPostalCode(), p.getCity(), country(p));
    }

    /** The profile's country, {@code PL} when it has none. */
    static String country(CompanyProfile p) {
        return p.getCountry() == null || p.getCountry().isBlank() ? "PL" : p.getCountry();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
