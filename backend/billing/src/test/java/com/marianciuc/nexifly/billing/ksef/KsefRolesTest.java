package com.marianciuc.nexifly.billing.ksef;

import static org.assertj.core.api.Assertions.assertThat;

import com.marianciuc.nexifly.billing.direct.DirectInvoiceRoles;
import org.junit.jupiter.api.Test;

/** {@link KsefRoles} duplicates two constants of {@code direct} (ksef must not import direct): they must not drift. */
class KsefRolesTest {

    @Test
    void roleSetsEqualTheirDirectCounterparts() {
        assertThat(KsefRoles.KSEF_ADMIN).isEqualTo(DirectInvoiceRoles.KSEF_ADMIN);
        assertThat(KsefRoles.SETTINGS_READ).isEqualTo(DirectInvoiceRoles.SETTINGS_WRITE);
    }
}
