package com.marianciuc.nexifly.commons.autoconfigure;

import java.time.Clock;

import com.marianciuc.nexifly.commons.http.InternalAuthInterceptor;
import com.marianciuc.nexifly.commons.http.InternalHttpProperties;
import com.marianciuc.nexifly.commons.http.InternalRestClients;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.web.client.RestClient;

/**
 * {@link InternalAuthInterceptor} and {@link InternalRestClients} for any service with {@code RestClient} on the
 * classpath (servlet or not). Same secret/opt-out properties as {@link NexlifySecurityAutoConfiguration}.
 */
@AutoConfiguration(after = NexlifyTimeAutoConfiguration.class,
        afterName = "org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration")
@ConditionalOnClass(RestClient.class)
@EnableConfigurationProperties(InternalHttpProperties.class)
public class NexlifyInternalHttpAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public InternalAuthInterceptor nexlifyInternalAuthInterceptor(
            @Value("${" + NexlifySecurityAutoConfiguration.SECRET_PROPERTY + ":${NEXLIFY_INTERNAL_SECRET:}}") String secret,
            @Value("${" + NexlifySecurityAutoConfiguration.ALLOW_INSECURE_PROPERTY + ":false}") boolean allowInsecureDev,
            ObjectProvider<Clock> clock) {
        return new InternalAuthInterceptor(secret, allowInsecureDev, clock.getIfAvailable(Clock::systemUTC));
    }

    @Bean
    @ConditionalOnMissingBean
    public InternalRestClients nexlifyInternalRestClients(ObjectProvider<RestClient.Builder> builders,
                                                         InternalAuthInterceptor interceptor,
                                                         InternalHttpProperties properties) {
        // Boot's RestClient.Builder bean is a prototype: getIfAvailable() yields a fresh one per call.
        return new InternalRestClients(() -> builders.getIfAvailable(RestClient::builder), interceptor, properties);
    }
}
