package com.marianciuc.nexifly.inventory.partner;

import com.marianciuc.nexifly.inventory.partner.RegistryDtos.RegistryLookupResult;

/** Port to the public registries (through the integration service). Never throws: failures are UNAVAILABLE. */
public interface RegistryLookupClient {

    /** @param nip normalized, valid NIP */
    RegistryLookupResult lookup(String nip);
}
