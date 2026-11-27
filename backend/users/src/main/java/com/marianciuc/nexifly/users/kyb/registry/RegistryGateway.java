package com.marianciuc.nexifly.users.kyb.registry;

import java.util.UUID;

/**
 * Port to the integration registry ACL (ADR-030): users never talks to registries itself. Checks are asynchronous
 * (202 + {@code RegistryCheckCompleted} event); the lookup is synchronous (NIP autofill, IBAN change).
 * Implementations throw {@link RegistryUnavailable} when integration cannot be reached.
 */
public interface RegistryGateway {

    /** @return the integration {@code checkId} (the same for repeated requests of one case) */
    UUID requestChecks(RegistryApi.CheckRequest request);

    RegistryApi.Lookup lookup(String nip, String iban);

    class RegistryUnavailable extends RuntimeException {
        public RegistryUnavailable(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
