package com.marianciuc.nexifly.notification.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Role CSV of the recipient projection: blanks and padding are ignored. */
class RecipientEnTest {

    @Test
    void roleSetIgnoresBlankSegments() {
        RecipientEn r = new RecipientEn();
        assertThat(r.roleSet()).isEmpty();
        r.setRoles(" PURCHASER, ,COMPANY_FINANCE,,");
        assertThat(r.roleSet()).containsExactlyInAnyOrder("PURCHASER", "COMPANY_FINANCE");
    }
}
