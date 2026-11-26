package com.marianciuc.nexifly.commons.autoconfigure;

import java.time.Clock;
import java.util.Optional;
import java.util.function.Function;

import javax.sql.DataSource;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.idempotency.IdempotencyKeyFilter;
import com.marianciuc.nexifly.commons.idempotency.IdempotencyProperties;
import com.marianciuc.nexifly.commons.idempotency.IdempotencyStore;
import com.marianciuc.nexifly.commons.idempotency.JdbcIdempotencyStore;
import com.marianciuc.nexifly.commons.idempotency.RedisIdempotencyStore;
import com.marianciuc.nexifly.commons.security.GatewayHeaders;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.util.ClassUtils;

/**
 * {@link IdempotencyKeyFilter} with a Redis store (when a {@code StringRedisTemplate} bean exists) or a JDBC store
 * (when a {@code DataSource} exists); a service may declare its own {@link IdempotencyStore} bean instead.
 * Disabled with {@code nexlify.idempotency.enabled=false}.
 */
@AutoConfiguration(after = NexlifyTimeAutoConfiguration.class, afterName = {
        "org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration",
        "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
        "org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration"})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnBooleanProperty(name = "nexlify.idempotency.enabled", matchIfMissing = true)
@EnableConfigurationProperties(IdempotencyProperties.class)
@Import({NexlifyIdempotencyAutoConfiguration.RedisStoreConfiguration.class,
        NexlifyIdempotencyAutoConfiguration.JdbcStoreConfiguration.class})
public class NexlifyIdempotencyAutoConfiguration {

    /** Just after Spring Security's filter chain (order -100), so the authenticated user is known. */
    public static final int FILTER_ORDER = -100 + 10;

    @Bean
    public FilterRegistrationBean<IdempotencyKeyFilter> nexlifyIdempotencyKeyFilter(
            ObjectProvider<IdempotencyStore> store, IdempotencyProperties properties) {
        IdempotencyStore resolved = store.getIfAvailable();
        FilterRegistrationBean<IdempotencyKeyFilter> registration = new FilterRegistrationBean<>(
                new IdempotencyKeyFilter(resolved, properties, userResolver()));
        registration.setOrder(FILTER_ORDER);
        registration.setName("nexlifyIdempotencyKeyFilter");
        registration.setEnabled(resolved != null);
        return registration;
    }

    /**
     * The authenticated gateway user. Without Spring Security on the classpath, falls back to the raw
     * {@code X-User-Id} header; with it, unauthenticated requests are not deduplicated.
     */
    static Function<HttpServletRequest, Optional<String>> userResolver() {
        if (ClassUtils.isPresent("org.springframework.security.core.context.SecurityContextHolder",
                NexlifyIdempotencyAutoConfiguration.class.getClassLoader())) {
            return SecurityUser::resolve;
        }
        return request -> Optional.ofNullable(request.getHeader(GatewayHeaders.USER_ID))
                .map(String::trim).filter(s -> !s.isEmpty());
    }

    private static final class SecurityUser {

        static Optional<String> resolve(HttpServletRequest request) {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.getPrincipal() instanceof CurrentUser user) {
                return Optional.of(user.userId().toString());
            }
            return Optional.empty();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(StringRedisTemplate.class)
    @ConditionalOnBean(StringRedisTemplate.class)
    static class RedisStoreConfiguration {

        @Bean
        @ConditionalOnMissingBean(IdempotencyStore.class)
        public RedisIdempotencyStore redisIdempotencyStore(StringRedisTemplate redis) {
            return new RedisIdempotencyStore(redis);
        }
    }

    /** Only without Redis: member-class processing order is not guaranteed, so do not rely on @Import order. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(JdbcTemplate.class)
    @ConditionalOnBean(DataSource.class)
    @ConditionalOnMissingBean(type = "org.springframework.data.redis.core.StringRedisTemplate")
    static class JdbcStoreConfiguration {

        /** No init method: the table is created on first use, after Flyway (see {@link JdbcIdempotencyStore}). */
        @Bean
        @ConditionalOnMissingBean(IdempotencyStore.class)
        public JdbcIdempotencyStore jdbcIdempotencyStore(DataSource dataSource, ObjectProvider<Clock> clock) {
            return new JdbcIdempotencyStore(new JdbcTemplate(dataSource), clock.getIfAvailable(Clock::systemUTC));
        }
    }
}
