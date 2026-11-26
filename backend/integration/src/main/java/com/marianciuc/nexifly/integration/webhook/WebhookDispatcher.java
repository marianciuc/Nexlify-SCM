package com.marianciuc.nexifly.integration.webhook;

import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.integration.config.IntegrationProperties;
import com.marianciuc.nexifly.integration.events.IntegrationEvents;
import com.marianciuc.nexifly.integration.support.SecretCipher;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Performs one delivery attempt: SSRF re-check after DNS, HMAC signature, POST with a 5 s timeout, then
 * DELIVERED / RETRYING (backoff) / DEAD + {@code OutboundDeliveryFailed}. 20 consecutive failures disable the
 * subscription (spec 24 §6).
 */
public class WebhookDispatcher {

    private static final Logger log = LoggerFactory.getLogger(WebhookDispatcher.class);

    private final WebhookRepository webhooks;
    private final WebhookDeliveryRepository deliveries;
    private final WebhookTransport transport;
    private final SsrfGuard ssrf;
    private final SecretCipher cipher;
    private final IntegrationEvents events;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final IntegrationProperties.Webhooks config;

    public WebhookDispatcher(WebhookRepository webhooks, WebhookDeliveryRepository deliveries,
                             WebhookTransport transport, SsrfGuard ssrf, SecretCipher cipher,
                             IntegrationEvents events, TransactionTemplate tx, Clock clock,
                             IntegrationProperties.Webhooks config) {
        this.webhooks = webhooks;
        this.deliveries = deliveries;
        this.transport = transport;
        this.ssrf = ssrf;
        this.cipher = cipher;
        this.events = events;
        this.tx = tx;
        this.clock = clock;
        this.config = config;
    }

    /** @return the transport response of this attempt (empty when the delivery was not attempted) */
    public Optional<WebhookTransport.Response> attempt(UUID deliveryId) {
        WebhookDeliveryEn delivery = deliveries.findById(deliveryId).orElse(null);
        if (delivery == null || !delivery.isOpen()) {
            return Optional.empty();
        }
        WebhookEn webhook = webhooks.findById(delivery.getWebhookId()).orElse(null);
        if (webhook == null) {
            return Optional.empty();
        }
        if (WebhookEn.DISABLED.equals(webhook.getStatus()) && !delivery.isTest() && delivery.getResendOf() == null) {
            tx.executeWithoutResult(s -> {
                delivery.setStatus(WebhookDeliveryEn.DEAD);
                delivery.setLastError("Subskrypcja wyłączona");
                delivery.setNextAttemptAt(null);
                deliveries.save(delivery);
            });
            return Optional.empty();
        }
        WebhookTransport.Response response;
        Instant now = clock.instant();
        try {
            URI uri = ssrf.validateForSend(delivery.getUrl());
            long t = now.getEpochSecond();
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put(WebhookSigner.HEADER, WebhookSigner.header(t, delivery.getPayload(), secretsOf(webhook, now)));
            headers.put("X-Nexlify-Event-Id", delivery.getEventId().toString());
            headers.put("X-Nexlify-Event-Type", delivery.getEvent());
            headers.put("X-Nexlify-Delivery-Id", delivery.getId().toString());
            response = transport.post(uri, headers, delivery.getPayload(), config.timeout());
        } catch (ValidationException blocked) {
            response = new WebhookTransport.Response(0, 0, "", blocked.getCode() + ": " + blocked.getMessage());
        }
        WebhookTransport.Response result = response;
        tx.executeWithoutResult(s -> record(delivery, webhook, result));
        return Optional.of(result);
    }

    private List<String> secretsOf(WebhookEn webhook, Instant now) {
        List<String> secrets = new ArrayList<>(2);
        secrets.add(cipher.decrypt(webhook.getSecretEnc()));
        if (webhook.getPreviousSecretEnc() != null && webhook.getPreviousSecretExpiresAt() != null
                && webhook.getPreviousSecretExpiresAt().isAfter(now)) {
            secrets.add(cipher.decrypt(webhook.getPreviousSecretEnc()));
        }
        return secrets;
    }

    void record(WebhookDeliveryEn delivery, WebhookEn webhook, WebhookTransport.Response response) {
        Instant now = clock.instant();
        delivery.setAttempt(delivery.getAttempt() + 1);
        delivery.setCode(response.code() == 0 ? null : response.code());
        delivery.setDurationMs(response.code() == 0 ? null : (int) Math.min(Integer.MAX_VALUE, response.durationMs()));
        webhook.setLastDeliveryAt(now);
        webhook.setLastCode(response.code() == 0 ? null : response.code());
        if (response.ok()) {
            delivery.setStatus(WebhookDeliveryEn.DELIVERED);
            delivery.setNextAttemptAt(null);
            delivery.setLastError(null);
            webhook.setConsecutiveFailures(0);
        } else {
            delivery.setLastError(response.error() != null ? response.error() : "HTTP " + response.code());
            webhook.setConsecutiveFailures(webhook.getConsecutiveFailures() + 1);
            Optional<Duration> next = RetrySchedule.nextDelay(delivery.getAttempt(), delivery.getMaxAttempts());
            if (next.isPresent()) {
                delivery.setStatus(WebhookDeliveryEn.RETRYING);
                delivery.setNextAttemptAt(now.plus(next.get()));
            } else {
                delivery.setStatus(WebhookDeliveryEn.DEAD);
                delivery.setNextAttemptAt(null);
                events.outboundDeliveryFailed(webhook.getId(), webhook.getCompanyId(), delivery.getEventId(),
                        delivery.getAttempt(), delivery.getCode());
            }
            if (webhook.getConsecutiveFailures() >= config.disableAfterFailures()) {
                log.warn("Webhook {} disabled after {} consecutive failures", webhook.getId(),
                        webhook.getConsecutiveFailures());
                webhook.setStatus(WebhookEn.DISABLED);
            }
        }
        deliveries.save(delivery);
        refreshStatus(webhook);
        webhook.setUpdatedAt(now);
        webhooks.save(webhook);
    }

    /** ACTIVE unless disabled or some delivery is still waiting for a retry. */
    void refreshStatus(WebhookEn webhook) {
        if (WebhookEn.DISABLED.equals(webhook.getStatus())) {
            return;
        }
        deliveries.flush();
        long open = deliveries.countByWebhookIdAndStatusIn(webhook.getId(), List.of(WebhookDeliveryEn.RETRYING));
        webhook.setStatus(open > 0 ? WebhookEn.RETRYING : WebhookEn.ACTIVE);
    }
}
