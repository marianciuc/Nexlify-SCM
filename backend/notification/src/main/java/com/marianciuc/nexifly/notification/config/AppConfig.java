package com.marianciuc.nexifly.notification.config;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * The recipient-touch interceptor is injected by bean name as a plain {@link HandlerInterceptor}: config does not
 * depend on the service package (T-ARCH-01c, no config ↔ service cycle).
 */
@Configuration
@EnableScheduling
@EnableConfigurationProperties(NotificationProperties.class)
public class AppConfig implements WebMvcConfigurer {

    private final HandlerInterceptor recipientTouchInterceptor;

    public AppConfig(@Qualifier("recipientTouchInterceptor") HandlerInterceptor recipientTouchInterceptor) {
        this.recipientTouchInterceptor = recipientTouchInterceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(recipientTouchInterceptor).addPathPatterns("/api/**");
    }
}
