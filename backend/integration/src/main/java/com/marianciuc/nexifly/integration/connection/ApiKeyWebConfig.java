package com.marianciuc.nexifly.integration.connection;

import com.marianciuc.nexifly.integration.plan.EntitlementsProjection;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Runs {@link ApiKeyCallGuard} on the endpoints an API key may reach through the gateway (WS-0b). Not a component of
 * its own, so web slices without the repository / projection simply have no guard.
 */
@Configuration
class ApiKeyWebConfig implements WebMvcConfigurer {

    private final ObjectProvider<ConnectionRepository> connections;
    private final ObjectProvider<EntitlementsProjection> entitlements;

    ApiKeyWebConfig(ObjectProvider<ConnectionRepository> connections, ObjectProvider<EntitlementsProjection> entitlements) {
        this.connections = connections;
        this.entitlements = entitlements;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        ConnectionRepository repository = connections.getIfAvailable();
        EntitlementsProjection projection = entitlements.getIfAvailable();
        if (repository != null && projection != null) {
            registry.addInterceptor(new ApiKeyCallGuard(repository, projection))
                    .addPathPatterns("/api/v1/imports/**", "/api/v1/exports/**");
        }
    }
}
