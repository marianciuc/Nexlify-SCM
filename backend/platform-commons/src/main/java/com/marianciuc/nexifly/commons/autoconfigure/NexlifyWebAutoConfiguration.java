package com.marianciuc.nexifly.commons.autoconfigure;

import com.marianciuc.nexifly.commons.context.CorrelationIdFilter;
import com.marianciuc.nexifly.commons.context.TenantGuard;
import com.marianciuc.nexifly.commons.web.ConstraintViolationProblemAdvice;
import com.marianciuc.nexifly.commons.web.FallbackProblemAdvice;
import com.marianciuc.nexifly.commons.web.OptimisticLockProblemAdvice;
import com.marianciuc.nexifly.commons.web.ProblemDetailAdvice;
import com.marianciuc.nexifly.commons.web.SecurityProblemAdvice;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/** Correlation id filter, ProblemDetail advices and {@link TenantGuard} for servlet services. */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnBooleanProperty(name = "nexlify.web.enabled", matchIfMissing = true)
public class NexlifyWebAutoConfiguration {

    @Bean
    public FilterRegistrationBean<CorrelationIdFilter> nexlifyCorrelationIdFilter() {
        FilterRegistrationBean<CorrelationIdFilter> registration = new FilterRegistrationBean<>(new CorrelationIdFilter());
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        registration.setName("nexlifyCorrelationIdFilter");
        return registration;
    }

    @Bean
    public ProblemDetailAdvice nexlifyProblemDetailAdvice() {
        return new ProblemDetailAdvice();
    }

    @Bean
    public FallbackProblemAdvice nexlifyFallbackProblemAdvice() {
        return new FallbackProblemAdvice();
    }

    @Bean
    @ConditionalOnMissingBean
    public TenantGuard tenantGuard() {
        return new TenantGuard();
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "jakarta.validation.ConstraintViolationException")
    static class ValidationAdviceConfiguration {

        @Bean
        public ConstraintViolationProblemAdvice nexlifyConstraintViolationProblemAdvice() {
            return new ConstraintViolationProblemAdvice();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.springframework.dao.OptimisticLockingFailureException")
    static class OptimisticLockAdviceConfiguration {

        @Bean
        public OptimisticLockProblemAdvice nexlifyOptimisticLockProblemAdvice() {
            return new OptimisticLockProblemAdvice();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.springframework.security.access.AccessDeniedException")
    static class SecurityAdviceConfiguration {

        @Bean
        public SecurityProblemAdvice nexlifySecurityProblemAdvice() {
            return new SecurityProblemAdvice();
        }
    }
}
