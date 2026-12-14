package com.marianciuc.nexifly.commons.autoconfigure;

import javax.sql.DataSource;

import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * ShedLock for every service with a database (ADR-019, note 29 §6a, BL-16): JDBC provider on the {@code shedlock}
 * table of the service schema ({@code db/commons/V0_3__shedlock.sql}), DB time, so pod clocks do not matter. Enabled
 * independently of the outbox relay, so a service's own singleton jobs ({@code @SchedulerLock}) are locked even when
 * it does not publish. The lock advice runs <b>outside</b> {@code @Transactional} (higher precedence), so a lock is
 * released only after the job's transaction has committed.
 */
@AutoConfiguration(afterName = {
        "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
        "org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration"})
@ConditionalOnClass({JdbcTemplate.class, LockProvider.class, JdbcTemplateLockProvider.class})
@ConditionalOnBean(DataSource.class)
@ConditionalOnBooleanProperty(name = "nexlify.scheduling.lock.enabled", matchIfMissing = true)
@EnableSchedulerLock(defaultLockAtMostFor = "PT30S", order = Ordered.HIGHEST_PRECEDENCE + 100)
public class NexlifySchedulingAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public LockProvider lockProvider(DataSource dataSource) {
        return new JdbcTemplateLockProvider(JdbcTemplateLockProvider.Configuration.builder()
                .withJdbcTemplate(new JdbcTemplate(dataSource))
                .usingDbTime()
                .build());
    }
}
