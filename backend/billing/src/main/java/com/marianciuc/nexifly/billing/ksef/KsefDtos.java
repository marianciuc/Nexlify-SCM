package com.marianciuc.nexifly.billing.ksef;

/** Request and response bodies of the KSeF settings. The certificate and key are in neither. */
public final class KsefDtos {

    private KsefDtos() {
    }

    /**
     * Every field is optional: {@code null} leaves the current value. A blank {@code contextNip} resets it to the
     * company's own NIP. Enabling needs {@code acknowledgeSharedEnvironment = true} in the same request.
     * {@code version} is the optimistic lock (null skips the check; a stale one is 409 {@code CONCURRENT_UPDATE}).
     */
    public record KsefSettingsInput(Boolean enabled, String contextNip, Boolean sendWithoutNip,
                                    Boolean acknowledgeSharedEnvironment, Long version) {
    }

    /**
     * {@code mode} is the deployment's {@code billing.ksef.mode}; {@code contextNip} is the one in force (the
     * company's own NIP when none was set); the certificate appears only as its fingerprint (SHA-256 of the DER,
     * hex) and end of validity (ISO instant). {@code last*} is the result of the latest connection check.
     */
    public record KsefSettingsView(boolean enabled, String environment, String mode, String companyNip,
                                   String contextNip, boolean sendWithoutNip, String certificateFingerprint,
                                   String certificateValidTo, String lastCheckAt, Boolean lastCheckOk,
                                   String lastCheckMessage, long version) {
    }
}
