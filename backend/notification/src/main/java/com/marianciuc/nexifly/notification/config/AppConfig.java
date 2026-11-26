package com.marianciuc.nexifly.notification.config;

import com.marianciuc.nexifly.notification.service.RecipientTouchInterceptor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@EnableScheduling
@EnableConfigurationProperties(NotificationProperties.class)
public class AppConfig implements WebMvcConfigurer {

    private final RecipientTouchInterceptor recipientTouchInterceptor;

    public AppConfig(RecipientTouchInterceptor recipientTouchInterceptor) {
        this.recipientTouchInterceptor = recipientTouchInterceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(recipientTouchInterceptor).addPathPatterns("/api/**");
    }
}
