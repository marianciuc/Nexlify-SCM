package com.marianciuc.nexifly.integration.registry;

import java.util.Optional;

/**
 * Registry ports (note 24 §5.5, WP-32). {@link Optional#empty()} = the registry answered "not found";
 * {@link RegistryUnavailableException} = it did not answer usefully (the caller turns it into UNAVAILABLE).
 */
public final class RegistryPorts {

    private RegistryPorts() {
    }

    /** Biała lista VAT (MF). */
    public interface VatWhiteListPort {
        Optional<RegistryRecord> check(String nip, String iban);
    }

    /** GUS REGON (BIR1). */
    public interface RegonPort {
        Optional<RegistryRecord> find(String nip);
    }

    /** KRS, odpis aktualny. */
    public interface KrsPort {
        Optional<RegistryRecord> extract(String krs);
    }

    /** CEIDG v2 (sole traders). */
    public interface CeidgPort {
        Optional<RegistryRecord> find(String nip);
    }

    /** VIES (EU VAT number {@code PL<nip>}). */
    public interface ViesPort {
        Optional<RegistryRecord> check(String nip);
    }
}
