package com.marianciuc.nexifly.billing.company;

import java.time.Clock;
import java.util.Optional;
import java.util.UUID;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Real seller/buyer requisites for invoices (fixes F-19: no random company ids or hard-coded NIP). Order of
 * sources: the command payload (when it carries name + NIP) → users {@code billing-profile} → the local snapshot.
 * Nothing found → {@link CompanyProfileUnavailableException} (transient, deliberately not a DomainException so the
 * commons Kafka error handler retries it) → finally {@code billing-commands.DLT}; the saga repeats
 * {@code IssueInvoices} (vault 41 F3). Only Kafka handlers and jobs resolve profiles, so no HTTP error code exists
 * for this case (the former {@code BILLING_COMPANY_PROFILE_UNAVAILABLE} constant was never thrown).
 */
@Service
@RequiredArgsConstructor
public class CompanyDirectory {

    private final CompanyProfileRepository repository;
    private final UsersClient usersClient;
    private final Clock clock;

    public CompanyProfile resolve(CompanyData hint) {
        UUID id = hint.companyId();
        Optional<CompanyProfile> local = repository.findById(id);
        if (hint.complete()) {
            CompanyProfile p = local.orElseGet(() -> new CompanyProfile(id, hint.name(), hint.nip(), hint.address(), hint.iban()));
            p.setName(hint.name());
            p.setNip(hint.nip());
            if (hint.address() != null) p.setAddress(hint.address());
            if (hint.iban() != null) p.setIban(hint.iban());
            p.setSyncedAt(clock.instant());
            return repository.save(p);
        }
        Optional<CompanyProfile> remote = usersClient.fetchBillingProfile(id);
        if (remote.isPresent()) {
            CompanyProfile fresh = remote.get();
            CompanyProfile p = local.orElse(fresh);
            if (p != fresh) {
                p.setName(fresh.getName());
                p.setNip(fresh.getNip());
                p.setAddress(fresh.getAddress());
                p.setStreet(fresh.getStreet());
                p.setPostalCode(fresh.getPostalCode());
                p.setCity(fresh.getCity());
                p.setCountry(fresh.getCountry());
                p.setIban(fresh.getIban());
                p.setKybRisk(fresh.getKybRisk());
                p.setKybVerified(fresh.isKybVerified());
                if (fresh.getVerifiedAt() != null) p.setVerifiedAt(fresh.getVerifiedAt());
                if (fresh.getEmail() != null) p.setEmail(fresh.getEmail());
            }
            p.setSyncedAt(clock.instant());
            return repository.save(p);
        }
        return local.filter(CompanyProfile::isComplete).orElseThrow(() -> new CompanyProfileUnavailableException(
                "No billing profile for company " + id
                        + " (users unavailable and no snapshot)"));
    }

    public Optional<CompanyProfile> find(UUID companyId) {
        return companyId == null ? Optional.empty() : repository.findById(companyId);
    }

    public String nameOf(UUID companyId) {
        return find(companyId).map(CompanyProfile::getName).orElse("");
    }
}
