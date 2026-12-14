package com.marianciuc.nexifly.billing.web;

import java.util.Map;

import com.marianciuc.nexifly.billing.config.SecurityConfig;
import com.marianciuc.nexifly.billing.payment.StripeWebhookService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Public; authenticated only by {@code Stripe-Signature} over the raw body (400 when invalid). */
@RestController
@RequiredArgsConstructor
public class StripeWebhookController {

    private final StripeWebhookService service;

    @PostMapping(SecurityConfig.WEBHOOK_PATH)
    public Map<String, Object> handle(@RequestBody String payload,
                                      @RequestHeader(value = "Stripe-Signature", required = false) String signature) {
        return Map.of("received", true, "result", service.handle(payload, signature).name());
    }
}
