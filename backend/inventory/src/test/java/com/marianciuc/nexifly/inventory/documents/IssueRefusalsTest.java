package com.marianciuc.nexifly.inventory.documents;

import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.UUID;

import org.junit.jupiter.api.Test;

class IssueRefusalsTest {

    @Test
    void aFailingRecorderNeverTurnsTheRefusalIntoAnError() {
        IssueRefusals failing = (company, warehouse, product, type, requested, available) -> {
            throw new IllegalStateException("db down");
        };
        assertThatCode(() -> IssueRefusals.recordQuietly(failing, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "WZ", 9, 5)).doesNotThrowAnyException();
        assertThatCode(() -> IssueRefusals.recordQuietly(null, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "WZ", 9, 5)).doesNotThrowAnyException();
    }
}
