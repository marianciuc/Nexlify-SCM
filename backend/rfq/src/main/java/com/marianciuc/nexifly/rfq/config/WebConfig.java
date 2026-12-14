package com.marianciuc.nexifly.rfq.config;

import org.springframework.boot.tomcat.TomcatConnectorCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * {@code GET /api/v1/rfq/ZO%2F2026%2F11%2F0018}: the frontend addresses tenders by their human number, URL-encoded
 * (frontend map §1.5). Tomcat rejects {@code %2F} by default; pass it through so the path variable decodes to
 * {@code ZO/2026/11/0018} (the security firewall allows it too, see {@link SecurityConfig}).
 */
@Configuration
public class WebConfig {

    @Bean
    public TomcatConnectorCustomizer encodedSlashPassThrough() {
        return connector -> connector.setEncodedSolidusHandling("passthrough");
    }
}
