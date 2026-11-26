package com.marianciuc.nexifly.integration.webhook;

import com.marianciuc.nexifly.integration.webhook.WebhookDtos.RotatedSecret;
import com.marianciuc.nexifly.integration.webhook.WebhookDtos.SaveWebhookInput;
import com.marianciuc.nexifly.integration.webhook.WebhookDtos.TestWebhookInput;
import com.marianciuc.nexifly.integration.webhook.WebhookDtos.Webhook;
import com.marianciuc.nexifly.integration.webhook.WebhookDtos.WebhookDelivery;
import com.marianciuc.nexifly.integration.webhook.WebhookDtos.WebhookTestResult;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** {@code /api/v1/webhooks} — outgoing webhook subscriptions (SCR-807, DLG-812..814, SCR-811). COMPANY_ADMIN. */
@RestController
@RequestMapping("/api/v1/webhooks")
@PreAuthorize("hasRole('COMPANY_ADMIN')")
public class WebhookController {

    private final WebhookService service;

    public WebhookController(WebhookService service) {
        this.service = service;
    }

    @GetMapping
    public List<Webhook> list() {
        return service.list();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Webhook create(@Valid @RequestBody SaveWebhookInput input) {
        return service.create(input);
    }

    @PutMapping("/{id}")
    public Webhook update(@PathVariable String id, @Valid @RequestBody SaveWebhookInput input) {
        return service.update(WebhookService.parse(id), input);
    }

    @PostMapping("/{webhookId}/test")
    public WebhookTestResult test(@PathVariable String webhookId, @Valid @RequestBody TestWebhookInput input) {
        return service.test(WebhookService.parse(webhookId), input.event());
    }

    @PostMapping("/{webhookId}/secret/rotate")
    public RotatedSecret rotate(@PathVariable String webhookId) {
        return service.rotate(WebhookService.parse(webhookId));
    }

    @GetMapping("/deliveries")
    public List<WebhookDelivery> deliveries(@RequestParam(required = false) String webhookId) {
        return service.deliveries(webhookId);
    }

    @PostMapping("/deliveries/{deliveryId}/resend")
    public WebhookDelivery resend(@PathVariable String deliveryId) {
        return service.resend(WebhookService.parse(deliveryId));
    }
}
