package com.marianciuc.nexifly.inventory.mixup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class IssueRefusalLogTest {

    @Test
    void theWriteRunsOnAThreadOfItsOwn() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Thread> writer = new AtomicReference<>();
        doAnswer(i -> {
            writer.set(Thread.currentThread());
            done.countDown();
            return 1;
        }).when(jdbc).update(anyString(), any(Object[].class));
        IssueRefusalLog log = new IssueRefusalLog(jdbc);
        log.record(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "WZ", 9, 5);
        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(writer.get()).isNotSameAs(Thread.currentThread());
        log.stop();
    }

    @Test
    void aFailingWriteIsSwallowed() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        CountDownLatch done = new CountDownLatch(1);
        doAnswer(i -> {
            done.countDown();
            throw new IllegalStateException("db down");
        }).when(jdbc).update(anyString(), any(Object[].class));
        IssueRefusalLog log = new IssueRefusalLog(jdbc);
        log.record(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "WZ", 9, 5);
        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        log.stop();
    }
}
