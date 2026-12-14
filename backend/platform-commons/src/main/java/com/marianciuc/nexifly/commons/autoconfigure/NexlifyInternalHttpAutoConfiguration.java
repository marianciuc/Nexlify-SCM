package com.marianciuc.nexifly.commons.autoconfigure;

import java.time.Clock;

import com.marianciuc.nexifly.commons.http.InternalHttpProperties;
import com.marianciuc.nexifly.commons.http.InternalRestClients;
import com.marianciuc.nexifly.commons.http.InternalTokenProperties;
import com.marianciuc.nexifly.commons.http.InternalTokenProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.web.client.RestClient;

/**
 * {@link InternalTokenProvider} (client credentials of {@code nexlify-internal}) and {@link InternalRestClients} for
 * any service with {@code RestClient} on the classpath (servlet or not).
 */
@AutoConfiguration(after = NexlifyTimeAutoConfiguration.class,
        afterName = "org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration")
@ConditionalOnClass(RestClient.class)
@EnableConfigurationProperties({InternalHttpProperties.class, InternalTokenProperties.class})
public class NexlifyInternalHttpAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public InternalTokenProvider nexlifyInternalTokenProvider(InternalTokenProperties properties,
                                                              ObjectProvider<Clock> clock) {
        return new InternalTokenProvider(properties, clock.getIfAvailable(Clock::systemUTC));
    }

    @Bean
    @ConditionalOnMissingBean
    public InternalRestClients nexlifyInternalRestClients(ObjectProvider<RestClient.Builder> builders,
                                                         InternalTokenProvider tokens,
                                                         InternalHttpProperties properties) {
        // Boot's RestClient.Builder bean is a prototype: getIfAvailable() yields a fresh one per call.
        return new InternalRestClients(() -> builders.getIfAvailable(RestClient::builder), tokens, properties);
    }
}
