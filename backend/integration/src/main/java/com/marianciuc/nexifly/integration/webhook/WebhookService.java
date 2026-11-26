package com.marianciuc.nexifly.integration.webhook;

import com.marianciuc.nexifly.commons.context.TenantGuard;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.integration.config.IntegrationProperties;
import com.marianciuc.nexifly.integration.support.Actor;
import com.marianciuc.nexifly.integration.support.Hashing;
import com.marianciuc.nexifly.integration.support.SecretCipher;
import com.marianciuc.nexifly.integration.webhook.WebhookDtos.RotatedSecret;
import com.marianciuc.nexifly.integration.webhook.WebhookDtos.SaveWebhookInput;
import com.marianciuc.nexifly.integration.webhook.WebhookDtos.Webhook;
import com.marianciuc.nexifly.integration.webhook.WebhookDtos.WebhookDelivery;
import com.marianciuc.nexifly.integration.webhook.WebhookDtos.WebhookTestResult;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
public class WebhookService {

    static final String MASK = "whsec_••••••••••••••••••••";
    static final Duration ROTATION_GRACE = Duration.ofHours(24);
    private static final int LIST_LIMIT = 200;

    private final WebhookRepository webhooks;
    private final WebhookDeliveryRepository deliveries;
    private final WebhookDispatcher dispatcher;
    private final SsrfGuard ssrf;
    private final SecretCipher cipher;
    private final TenantGuard tenantGuard;
    private final Clock clock;
    private final JsonMapper json;
    private final IntegrationProperties props;

    public WebhookService(WebhookRepository webhooks, WebhookDeliveryRepository deliveries,
                          WebhookDispatcher dispatcher, SsrfGuard ssrf, SecretCipher cipher, TenantGuard tenantGuard,
                          Clock clock, JsonMapper json, IntegrationProperties props) {
        this.webhooks = webhooks;
        this.deliveries = deliveries;
        this.dispatcher = dispatcher;
        this.ssrf = ssrf;
        this.cipher = cipher;
        this.tenantGuard = tenantGuard;
        this.clock = clock;
        this.json = json;
        this.props = props;
    }

    @Transactional(readOnly = true)
    public List<Webhook> list() {
        return webhooks.findByCompanyIdOrderByCreatedAtAsc(Actor.companyId()).stream().map(WebhookService::toDto)
                .toList();
    }

    @Transactional
    public Webhook create(SaveWebhookInput input) {
        URI uri = ssrf.validateForSave(input.url());
        Instant now = clock.instant();
        WebhookEn w = new WebhookEn();
        w.setId(UUID.randomUUID());
        w.setCompanyId(Actor.companyId());
        w.setName(uri.getHost());
        w.setUrl(uri.toString());
        w.setEvents(String.join(",", new LinkedHashSet<>(input.events())));
        w.setStatus(WebhookEn.ACTIVE);
        String secret = newSecret();
        w.setSecretEnc(cipher.encrypt(secret));
        w.setSecretMask(mask(secret));
        w.setCreatedAt(now);
        w.setUpdatedAt(now);
        return toDto(webhooks.save(w));
    }

    @Transactional
    public Webhook update(UUID id, SaveWebhookInput input) {
        WebhookEn w = owned(id);
        URI uri = ssrf.validateForSave(input.url());
        w.setUrl(uri.toString());
        w.setName(uri.getHost());
        w.setEvents(String.join(",", new LinkedHashSet<>(input.events())));
        if (WebhookEn.DISABLED.equals(w.getStatus())) {
            // Saving again is the admin's explicit re-enable after fixing the endpoint.
            w.setStatus(WebhookEn.ACTIVE);
            w.setConsecutiveFailures(0);
        }
        w.setUpdatedAt(clock.instant());
        return toDto(webhooks.save(w));
    }

    /** DLG-813: a signed sample event sent now; a failure joins the normal retry schedule. */
    public WebhookTestResult test(UUID id, String event) {
        WebhookEn w = ownedReadOnly(id);
        ssrf.validateForSend(w.getUrl());
        UUID eventId = UUID.randomUUID();
        WebhookDeliveryEn d = newDelivery(w, eventId, event,
                payload(eventId, event, WebhookPayloads.sample(event)));
        d.setTest(true);
        d.setNextAttemptAt(null); // sent right here; the worker only sees it again if it needs a retry
        deliveries.save(d);
        WebhookTransport.Response r = dispatcher.attempt(d.getId())
                .orElse(new WebhookTransport.Response(0, 0, "", "not attempted"));
        String body = r.body() == null || r.body().isEmpty() ? (r.error() == null ? "" : r.error()) : r.body();
        return new WebhookTestResult(r.ok(), r.code(), r.durationMs(), body);
    }

    /** DLG-814: the new secret is returned once; the old one keeps signing for 24 h. */
    @Transactional
    public RotatedSecret rotate(UUID id) {
        WebhookEn w = owned(id);
        String secret = newSecret();
        w.setPreviousSecretEnc(w.getSecretEnc());
        w.setPreviousSecretExpiresAt(clock.instant().plus(ROTATION_GRACE));
        w.setSecretEnc(cipher.encrypt(secret));
        w.setSecretMask(mask(secret));
        w.setUpdatedAt(clock.instant());
        webhooks.save(w);
        return new RotatedSecret(secret);
    }

    @Transactional(readOnly = true)
    public List<WebhookDelivery> deliveries(String webhookId) {
        UUID companyId = Actor.companyId();
        PageRequest page = PageRequest.of(0, LIST_LIMIT);
        List<WebhookDeliveryEn> found;
        if (webhookId == null || webhookId.isBlank() || "all".equals(webhookId)) {
            found = deliveries.findByCompanyIdOrderByCreatedAtDesc(companyId, page);
        } else {
            UUID id = owned(parse(webhookId)).getId();
            found = deliveries.findByCompanyIdAndWebhookIdOrderByCreatedAtDesc(companyId, id, page);
        }
        return found.stream().map(WebhookService::toDto).toList();
    }

    /** SCR-811.01: manual re-delivery outside the backoff schedule; a success settles the pending retry. */
    public WebhookDelivery resend(UUID deliveryId) {
        WebhookDeliveryEn source = tenantGuard.requireOwned(deliveries.findById(deliveryId),
                WebhookDeliveryEn::getCompanyId);
        WebhookEn w = webhooks.findById(source.getWebhookId()).orElseThrow(() -> new NotFoundException("Not found"));
        WebhookDeliveryEn copy = newDelivery(w, source.getEventId(), source.getEvent(), source.getPayload());
        copy.setResendOf(source.getId());
        copy.setTest(source.isTest());
        copy.setAttempt(WebhookDeliveryEn.DELIVERED.equals(source.getStatus()) ? 0 : source.getAttempt());
        copy.setNextAttemptAt(null);
        deliveries.save(copy);
        dispatcher.attempt(copy.getId());
        WebhookDeliveryEn done = deliveries.findById(copy.getId()).orElseThrow();
        if (WebhookDeliveryEn.DELIVERED.equals(done.getStatus()) && source.isOpen()) {
            source.setStatus(WebhookDeliveryEn.DEAD);
            source.setNextAttemptAt(null);
            source.setLastError("Zastąpione ręcznym ponowieniem " + done.getId());
            deliveries.save(source);
            webhooks.findById(w.getId()).ifPresent(fresh -> {
                dispatcher.refreshStatus(fresh);
                webhooks.save(fresh);
            });
        }
        return toDto(done);
    }

    /**
     * Fan-out of one domain event to the subscriptions of the involved companies (consumer group
     * {@code integration-outbound}). Idempotent per (subscription, eventId).
     */
    @Transactional
    public int enqueue(Collection<UUID> companyIds, String event, UUID eventId, Instant occurredAt, Object data) {
        if (companyIds.isEmpty()) {
            return 0;
        }
        int created = 0;
        String payload = payload(eventId, event, occurredAt, data);
        for (WebhookEn w : webhooks.findByCompanyIdInAndStatusNot(List.copyOf(companyIds), WebhookEn.DISABLED)) {
            if (!w.eventList().contains(event)
                    || deliveries.existsByWebhookIdAndEventIdAndResendOfIsNullAndTestFalse(w.getId(), eventId)) {
                continue;
            }
            deliveries.save(newDelivery(w, eventId, event, payload));
            created++;
        }
        return created;
    }

    private WebhookDeliveryEn newDelivery(WebhookEn w, UUID eventId, String event, String payload) {
        WebhookDeliveryEn d = new WebhookDeliveryEn();
        d.setId(UUID.randomUUID());
        d.setWebhookId(w.getId());
        d.setCompanyId(w.getCompanyId());
        d.setEventId(eventId);
        d.setEvent(event);
        d.setUrl(w.getUrl());
        d.setPayload(payload);
        d.setStatus(WebhookDeliveryEn.PENDING);
        d.setMaxAttempts(props.webhooks().maxAttempts());
        d.setNextAttemptAt(clock.instant());
        d.setCreatedAt(clock.instant());
        return d;
    }

    private String payload(UUID eventId, String event, Object data) {
        return payload(eventId, event, clock.instant(), data);
    }

    private String payload(UUID eventId, String event, Instant occurredAt, Object data) {
        return json.writeValueAsString(WebhookPayloads.envelope(eventId, event, occurredAt, data));
    }

    private WebhookEn owned(UUID id) {
        return tenantGuard.requireOwned(webhooks.findById(id), WebhookEn::getCompanyId);
    }

    private WebhookEn ownedReadOnly(UUID id) {
        return owned(id);
    }

    static UUID parse(String raw) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            throw new NotFoundException("Resource not found");
        }
    }

    static String newSecret() {
        return "whsec_" + Hashing.randomToken(28);
    }

    static String mask(String secret) {
        return MASK + secret.substring(secret.length() - 4);
    }

    static Webhook toDto(WebhookEn w) {
        return new Webhook(w.getId().toString(), w.getUrl(), w.eventList(), w.getStatus(), w.getLastDeliveryAt(),
                w.getLastCode(), w.getSecretMask(), w.getName());
    }

    /** Internal PENDING (not yet attempted) is shown as RETRYING with its scheduled time; DEAD is FAILED. */
    static WebhookDelivery toDto(WebhookDeliveryEn d) {
        String status = switch (d.getStatus()) {
            case WebhookDeliveryEn.DELIVERED -> "DELIVERED";
            case WebhookDeliveryEn.DEAD -> "FAILED";
            default -> "RETRYING";
        };
        return new WebhookDelivery(d.getId().toString(), d.getWebhookId().toString(), d.getCreatedAt(), d.getEvent(),
                d.getUrl(), d.getCode(), Math.max(1, d.getAttempt()), d.getMaxAttempts(), d.getDurationMs(), status,
                d.isOpen() ? d.getNextAttemptAt() : null);
    }
}
