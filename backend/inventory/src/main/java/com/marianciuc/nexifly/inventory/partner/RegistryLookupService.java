package com.marianciuc.nexifly.inventory.partner;

import java.util.List;

import org.springframework.stereotype.Service;

import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.partner.RegistryDtos.RegistryLookupResult;
import com.marianciuc.nexifly.inventory.partner.RegistryDtos.RegistryLookupView;

/** Fills the "new counterparty" form from the registries and says whether the NIP is already in the directory. */
@Service
public class RegistryLookupService {

    static final String REGISTRY_UNAVAILABLE = "REGISTRY_UNAVAILABLE";

    private final RegistryLookupClient client;
    private final CounterpartyRepository repository;

    public RegistryLookupService(RegistryLookupClient client, CounterpartyRepository repository) {
        this.client = client;
        this.repository = repository;
    }

    /** Always answers (an unreachable registry is {@code UNAVAILABLE} with a warning); an invalid NIP is 422. */
    public RegistryLookupView lookup(String rawNip) {
        String nip = Nip.normalize(rawNip);
        if (nip == null || !Nip.isValid(nip)) {
            String shown = nip == null ? "" : nip.length() > 32 ? nip.substring(0, 32) + "..." : nip;
            throw new ValidationException("COUNTERPARTY_NIP_INVALID", "NIP check digit or length is invalid: " + shown,
                    List.of(new FieldViolation("nip", "COUNTERPARTY_NIP_INVALID",
                            "NIP must have 10 digits and a valid check digit")));
        }
        RegistryLookupResult r = client.lookup(nip);
        var existing = repository.findFirstByCompanyIdAndNip(Caller.companyId(), nip);
        boolean unavailable = RegistryDtos.UNAVAILABLE.equals(r.result());
        return new RegistryLookupView(r.result(), unavailable ? REGISTRY_UNAVAILABLE : null, r.mode(), r.name(),
                r.street(), r.postalCode(), r.city(), r.regon(), r.krs(), r.vatStatus(), existing.isPresent(),
                existing.map(Counterparty::getId).orElse(null));
    }
}
