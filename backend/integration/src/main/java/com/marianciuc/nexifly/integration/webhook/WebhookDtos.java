package com.marianciuc.nexifly.integration.webhook;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

/** Wire types of {@code frontend/src/api/company/types.ts} (webhooks part). */
public final class WebhookDtos {

    public static final String EVENT_PATTERN = "order\\.status_changed|invoice\\.issued|shipment\\.delivered|rfq\\.awarded";

    private WebhookDtos() {
    }

    public record Webhook(String id, String url, List<String> events, String status, Instant lastDeliveryAt,
                          Integer lastCode, String secretMask, String name) {
    }

    public record SaveWebhookInput(String id, @NotBlank @Size(max = 1024) String url,
                                   @NotEmpty List<@Pattern(regexp = EVENT_PATTERN) String> events) {
    }

    public record WebhookDelivery(String id, String webhookId, Instant at, String event, String url, Integer code,
                                  int attempt, int maxAttempts, Integer durationMs, String status,
                                  Instant nextAttemptAt) {
    }

    public record TestWebhookInput(@NotNull @Pattern(regexp = EVENT_PATTERN) String event) {
    }

    public record WebhookTestResult(boolean ok, int code, long durationMs, String body) {
    }

    public record RotatedSecret(String secret) {
    }
}
