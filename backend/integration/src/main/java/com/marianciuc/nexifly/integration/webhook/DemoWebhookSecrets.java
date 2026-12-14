package com.marianciuc.nexifly.integration.webhook;

import com.marianciuc.nexifly.integration.support.SecretCipher;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Dev seed helper (profile {@code local}): seeded webhooks carry the placeholder {@code SEED}; replace it with a
 * random secret encrypted under the runtime KEK so test sends and rotations work on the demo data.
 */
@Component
@Profile("local")
public class DemoWebhookSecrets implements ApplicationRunner {

    private final JdbcTemplate jdbc;
    private final SecretCipher cipher;

    public DemoWebhookSecrets(JdbcTemplate jdbc, SecretCipher cipher) {
        this.jdbc = jdbc;
        this.cipher = cipher;
    }

    @Override
    public void run(ApplicationArguments args) {
        for (var id : jdbc.queryForList("SELECT id FROM webhooks WHERE secret_enc = 'SEED'", java.util.UUID.class)) {
            jdbc.update("UPDATE webhooks SET secret_enc = ? WHERE id = ? AND secret_enc = 'SEED'",
                    cipher.encrypt(WebhookService.newSecret()), id);
        }
    }
}
