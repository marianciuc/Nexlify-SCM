package com.marianciuc.nexifly.gateway.apikey;

import java.time.Clock;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;

@Configuration
@EnableConfigurationProperties(ApiKeyProperties.class)
public class ApiKeyConfiguration {

    @Bean
    public ApiKeyAuthGlobalFilter apiKeyAuthGlobalFilter(ReactiveStringRedisTemplate redis, ApiKeyProperties properties) {
        ApiKeyTokenSigner signer = properties.configured() ? new ApiKeyTokenSigner(properties, Clock.systemUTC()) : null;
        return new ApiKeyAuthGlobalFilter(redis, signer, Clock.systemUTC());
    }
}
