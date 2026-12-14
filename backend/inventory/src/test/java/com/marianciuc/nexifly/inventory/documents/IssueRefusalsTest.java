package com.marianciuc.nexifly.inventory.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class IssueRefusalsTest {

    @AfterEach
    void clear() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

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

    @Test
    void insideATransactionTheRefusalIsRecordedOnlyAfterRollback() {
        AtomicInteger calls = new AtomicInteger();
        IssueRefusals port = (c, w, p, t, requested, available) -> calls.incrementAndGet();
        TransactionSynchronizationManager.initSynchronization();
        IssueRefusals.recordQuietly(port, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "WZ", 9, 5);
        assertThat(calls).hasValue(0); // the posting transaction is still open: no second connection is touched
        List<TransactionSynchronization> sync = TransactionSynchronizationManager.getSynchronizations();
        sync.forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
        assertThat(calls).hasValue(1);
    }

    @Test
    void aCommittedTransactionRecordsNothing() {
        AtomicInteger calls = new AtomicInteger();
        IssueRefusals port = (c, w, p, t, requested, available) -> calls.incrementAndGet();
        TransactionSynchronizationManager.initSynchronization();
        IssueRefusals.recordQuietly(port, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "WZ", 9, 5);
        TransactionSynchronizationManager.getSynchronizations()
                .forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_COMMITTED));
        assertThat(calls).hasValue(0);
    }

    @Test
    void aFailingRecorderAfterRollbackIsSwallowed() {
        IssueRefusals failing = (c, w, p, t, requested, available) -> {
            throw new IllegalStateException("db down");
        };
        TransactionSynchronizationManager.initSynchronization();
        IssueRefusals.recordQuietly(failing, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "WZ", 9, 5);
        assertThatCode(() -> TransactionSynchronizationManager.getSynchronizations()
                .forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK)))
                .doesNotThrowAnyException();
    }
}
