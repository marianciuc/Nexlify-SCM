package com.marianciuc.nexifly.integration.webhook;

import com.marianciuc.nexifly.integration.config.IntegrationProperties;
import com.marianciuc.nexifly.integration.events.IntegrationEvents;
import com.marianciuc.nexifly.integration.support.SecretCipher;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration
public class WebhookConfig {

    @Bean
    public SsrfGuard ssrfGuard(IntegrationProperties props) {
        return new SsrfGuard(props.webhooks().allowedHosts(), props.webhooks().allowHttp());
    }

    @Bean
    public WebhookDispatcher webhookDispatcher(WebhookRepository webhooks, WebhookDeliveryRepository deliveries,
                                               WebhookTransport transport, SsrfGuard ssrf, SecretCipher cipher,
                                               IntegrationEvents events, PlatformTransactionManager txManager,
                                               Clock clock, IntegrationProperties props) {
        return new WebhookDispatcher(webhooks, deliveries, transport, ssrf, cipher, events,
                new TransactionTemplate(txManager), clock, props.webhooks());
    }
}
