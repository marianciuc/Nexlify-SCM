package com.marianciuc.nexifly.integration.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.marianciuc.nexifly.integration.config.IntegrationProperties;
import com.marianciuc.nexifly.integration.events.IntegrationEvents;
import com.marianciuc.nexifly.integration.support.SecretCipher;
import java.net.InetAddress;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

/** T-INT-06: retries with backoff → DEAD → OutboundDeliveryFailed; signed request; deactivation after failures. */
class WebhookDispatcherTest {

    private static final Instant NOW = Instant.parse("2026-11-26T10:00:00Z");
    private final WebhookRepository webhooks = mock(WebhookRepository.class);
    private final WebhookDeliveryRepository deliveries = mock(WebhookDeliveryRepository.class);
    private final IntegrationEvents events = mock(IntegrationEvents.class);
    private final TransactionTemplate tx = mock(TransactionTemplate.class);
    private final SecretCipher cipher = new SecretCipher("dGVzdC1rZXk=");
    private final AtomicReference<Map<String, String>> sentHeaders = new AtomicReference<>();
    private int nextCode = 200;
    private WebhookDispatcher dispatcher;
    private WebhookEn webhook;
    private WebhookDeliveryEn delivery;

    @BeforeEach
    void setUp() {
        WebhookTransport transport = (URI url, Map<String, String> headers, String body, Duration timeout) -> {
            sentHeaders.set(headers);
            return new WebhookTransport.Response(nextCode, 42, "{}", null);
        };
        SsrfGuard ssrf = new SsrfGuard(List.of(), false,
                host -> new InetAddress[]{InetAddress.getByName(host.startsWith("private") ? "10.0.0.1" : "93.184.216.34")});
        doTx();
        dispatcher = new WebhookDispatcher(webhooks, deliveries, transport, ssrf, cipher, events, tx,
                Clock.fixed(NOW, ZoneOffset.UTC), new IntegrationProperties.Webhooks(8, Duration.ofSeconds(5), 20, null, null));
        webhook = new WebhookEn();
        webhook.setId(UUID.randomUUID());
        webhook.setCompanyId(UUID.randomUUID());
        webhook.setStatus(WebhookEn.ACTIVE);
        webhook.setSecretEnc(cipher.encrypt("whsec_current"));
        delivery = new WebhookDeliveryEn();
        delivery.setId(UUID.randomUUID());
        delivery.setWebhookId(webhook.getId());
        delivery.setCompanyId(webhook.getCompanyId());
        delivery.setEventId(UUID.randomUUID());
        delivery.setEvent("order.status_changed");
        delivery.setUrl("https://erp.example.com/hook");
        delivery.setPayload("{\"id\":\"x\"}");
        delivery.setStatus(WebhookDeliveryEn.PENDING);
        delivery.setMaxAttempts(8);
        when(webhooks.findById(webhook.getId())).thenReturn(Optional.of(webhook));
        when(deliveries.findById(delivery.getId())).thenReturn(Optional.of(delivery));
    }

    @SuppressWarnings("unchecked")
    private void doTx() {
        when(tx.execute(any())).thenAnswer(inv -> ((TransactionCallback<Object>) inv.getArgument(0)).doInTransaction(null));
        org.mockito.Mockito.doAnswer(inv -> {
            ((java.util.function.Consumer<Object>) inv.getArgument(0)).accept(null);
            return null;
        }).when(tx).executeWithoutResult(any());
    }

    @Test
    void successIsDeliveredAndSignedWithTheCurrentSecret() {
        dispatcher.attempt(delivery.getId());

        assertThat(delivery.getStatus()).isEqualTo(WebhookDeliveryEn.DELIVERED);
        assertThat(delivery.getAttempt()).isEqualTo(1);
        assertThat(delivery.getCode()).isEqualTo(200);
        String signature = sentHeaders.get().get(WebhookSigner.HEADER);
        long t = NOW.getEpochSecond();
        assertThat(signature).isEqualTo("t=" + t + ",v1=" + WebhookSigner.hmacHex("whsec_current", t, "{\"id\":\"x\"}"));
        assertThat(sentHeaders.get()).containsEntry("X-Nexlify-Event-Id", delivery.getEventId().toString());
        assertThat(webhook.getLastCode()).isEqualTo(200);
    }

    @Test
    void duringRotationGraceBothSecretsSign() {
        webhook.setPreviousSecretEnc(cipher.encrypt("whsec_old"));
        webhook.setPreviousSecretExpiresAt(NOW.plusSeconds(3600));
        dispatcher.attempt(delivery.getId());
        assertThat(sentHeaders.get().get(WebhookSigner.HEADER).split(",v1=")).hasSize(3);
    }

    @Test
    void failureSchedulesRetryWithBackoff() {
        nextCode = 503;
        when(deliveries.countByWebhookIdAndStatusIn(any(), anyList())).thenReturn(1L);

        dispatcher.attempt(delivery.getId());

        assertThat(delivery.getStatus()).isEqualTo(WebhookDeliveryEn.RETRYING);
        assertThat(delivery.getNextAttemptAt()).isEqualTo(NOW.plus(Duration.ofMinutes(1)));
        assertThat(webhook.getStatus()).isEqualTo(WebhookEn.RETRYING);
        verify(events, never()).outboundDeliveryFailed(any(), any(), any(), anyInt(), any());
    }

    @Test
    void lastAttemptFailingGoesDeadAndPublishesOutboundDeliveryFailed() {
        nextCode = 500;
        delivery.setStatus(WebhookDeliveryEn.RETRYING);
        delivery.setAttempt(7);

        dispatcher.attempt(delivery.getId());

        assertThat(delivery.getStatus()).isEqualTo(WebhookDeliveryEn.DEAD);
        assertThat(delivery.getNextAttemptAt()).isNull();
        verify(events).outboundDeliveryFailed(eq(webhook.getId()), eq(webhook.getCompanyId()),
                eq(delivery.getEventId()), eq(8), eq(500));
    }

    @Test
    void twentyConsecutiveFailuresDisableTheSubscription() {
        nextCode = 502;
        webhook.setConsecutiveFailures(19);
        dispatcher.attempt(delivery.getId());
        assertThat(webhook.getStatus()).isEqualTo(WebhookEn.DISABLED);
    }

    @Test
    void privateAddressAfterDnsIsNotCalled() {
        delivery.setUrl("https://private.example.com/hook");
        dispatcher.attempt(delivery.getId());
        assertThat(sentHeaders.get()).isNull();
        assertThat(delivery.getStatus()).isEqualTo(WebhookDeliveryEn.RETRYING);
        assertThat(delivery.getLastError()).startsWith(SsrfGuard.CODE);
    }
}
