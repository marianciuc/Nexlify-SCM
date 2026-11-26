package com.marianciuc.nexifly.commons.autoconfigure;

import java.util.Map;
import java.util.Set;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;

/**
 * Sets {@code nexlify.security.allow-insecure-dev=true} with the LOWEST precedence (explicit configuration always
 * wins) when the application runs with the {@code local} or {@code test} profile, or inside a Spring Boot test
 * context ({@code @SpringBootTest}, {@code @WebMvcTest}, … — detected through the marker property
 * {@code <bootstrapper class name>=true} that Boot's test context bootstrappers inline into the environment).
 * Never enabled otherwise, so a production deployment without {@code NEXLIFY_INTERNAL_SECRET} fails to start.
 * Registered in {@code META-INF/spring.factories} under {@code org.springframework.boot.EnvironmentPostProcessor}.
 */
public class InsecureDevEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    public static final String PROPERTY_SOURCE_NAME = "nexlifyInsecureDevDefaults";
    static final Set<String> DEV_PROFILES = Set.of("local", "test");
    static final String BOOT_TEST_MARKER = "org.springframework.boot.test.context.SpringBootTestContextBootstrapper";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (isDevOrTest(environment)) {
            environment.getPropertySources().addLast(new MapPropertySource(PROPERTY_SOURCE_NAME,
                    Map.of(NexlifySecurityAutoConfiguration.ALLOW_INSECURE_PROPERTY, "true")));
        }
    }

    static boolean isDevOrTest(ConfigurableEnvironment environment) {
        for (String profile : environment.getActiveProfiles()) {
            if (DEV_PROFILES.contains(profile)) {
                return true;
            }
        }
        if (environment.containsProperty(BOOT_TEST_MARKER)) {
            return true;
        }
        // Slice bootstrappers (WebMvcTestContextBootstrapper, DataJpaTestContextBootstrapper, …) subclass
        // SpringBootTestContextBootstrapper and inline "<their own class name>=true".
        for (PropertySource<?> source : environment.getPropertySources()) {
            if (source instanceof EnumerablePropertySource<?> enumerable) {
                for (String name : enumerable.getPropertyNames()) {
                    if (name.startsWith("org.springframework.boot.") && name.endsWith("TestContextBootstrapper")) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    @Override
    public int getOrder() {
        // After ConfigDataEnvironmentPostProcessor so profiles from application.yaml are active.
        return Ordered.LOWEST_PRECEDENCE;
    }
}
