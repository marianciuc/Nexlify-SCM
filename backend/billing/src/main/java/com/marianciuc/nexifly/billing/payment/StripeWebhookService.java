package com.marianciuc.nexifly.billing.payment;

import java.util.List;
import java.util.Optional;

import com.marianciuc.nexifly.billing.common.BillingErrors;
import com.marianciuc.nexifly.billing.payment.gateway.StripeWebhookVerifier;
import com.marianciuc.nexifly.commons.error.DomainException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stripe webhook (vault 11 §4.2): signature first (400 on failure, nothing parsed before), then
 * {@code INSERT payment_events … ON CONFLICT DO NOTHING} for exactly-once (I5), then the effect — all in one
 * transaction, so a failing handler rolls the marker back and Stripe's retry is processed again. The raw JSON is
 * read directly (not Stripe's typed model) so an API-version mismatch cannot drop fields.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StripeWebhookService {

    private final StripeWebhookVerifier verifier;
    private final JsonMapper json;
    private final JdbcTemplate jdbc;
    private final PaymentService paymentService;
    private final RefundService refunds;
    private final List<WebhookEventHandler> handlers;

    public enum Result { PROCESSED, DUPLICATE, IGNORED }

    @Transactional
    public Result handle(String payload, String signature) {
        verifier.verify(payload, signature);
        JsonNode event;
        try {
            event = json.readTree(payload);
        } catch (RuntimeException e) {
            throw new DomainException(BillingErrors.WEBHOOK_SIGNATURE_INVALID, HttpStatus.BAD_REQUEST, "Unreadable event");
        }
        String eventId = text(event, "id");
        String type = text(event, "type");
        JsonNode obj = event.path("data").path("object");
        if (eventId == null || type == null) {
            throw new DomainException(BillingErrors.WEBHOOK_SIGNATURE_INVALID, HttpStatus.BAD_REQUEST, "Not a Stripe event");
        }
        WebhookEventHandler handler = handlers.stream().filter(h -> h.handles(type, event)).findFirst().orElse(null);
        String paymentId = text(obj.path("metadata"), "paymentId");
        Optional<OrderPayment> op = handler != null ? Optional.empty() : switch (type) {
            case "checkout.session.completed", "checkout.session.async_payment_succeeded",
                 "checkout.session.async_payment_failed", "checkout.session.expired" ->
                    paymentService.findForGateway(paymentId, text(obj, "id"), text(obj, "payment_intent"));
            case "payment_intent.payment_failed" -> paymentService.findForGateway(paymentId, null, text(obj, "id"));
            default -> Optional.empty();
        };
        int inserted = jdbc.update("""
                INSERT INTO payment_events (stripe_event_id, event_type, order_payment_id, payload)
                VALUES (?, ?, ?, CAST(? AS jsonb)) ON CONFLICT (stripe_event_id) DO NOTHING
                """, eventId, type, op.map(OrderPayment::getId).orElse(null), payload);
        if (inserted == 0) {
            return Result.DUPLICATE;
        }
        if (handler != null) {
            handler.handle(type, event);
            return Result.PROCESSED;
        }
        switch (type) {
            case "checkout.session.completed" -> op.ifPresent(p -> {
                String status = text(obj, "payment_status");
                if ("paid".equals(status) || "no_payment_required".equals(status)) {
                    paymentService.succeeded(p, text(obj, "payment_intent"), null);
                } else {
                    paymentService.processing(p, text(obj, "payment_intent"));
                }
            });
            case "checkout.session.async_payment_succeeded" ->
                    op.ifPresent(p -> paymentService.succeeded(p, text(obj, "payment_intent"), null));
            case "checkout.session.async_payment_failed" ->
                    op.ifPresent(p -> paymentService.failed(p, "PAYMENT_FAILED", OrderPayment.FAILED));
            case "checkout.session.expired" ->
                    op.ifPresent(p -> paymentService.failed(p, "EXPIRED", OrderPayment.CANCELLED));
            case "payment_intent.payment_failed" -> op.ifPresent(p -> {
                String code = text(obj.path("last_payment_error"), "decline_code");
                if (code == null) code = text(obj.path("last_payment_error"), "code");
                paymentService.failed(p, code == null ? "CARD_DECLINED" : code.toUpperCase(), OrderPayment.FAILED);
            });
            case "charge.refunded" -> {
                for (JsonNode r : obj.path("refunds").path("data")) {
                    String refundId = text(r, "id");
                    if (refundId != null && "succeeded".equals(text(r, "status"))) {
                        refunds.confirmStripeRefund(refundId);
                    }
                }
            }
            default -> {
                return Result.IGNORED;
            }
        }
        if (op.isEmpty() && !"charge.refunded".equals(type)) {
            log.info("Stripe event {} ({}) does not match a billing payment", eventId, type);
            return Result.IGNORED;
        }
        return Result.PROCESSED;
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n == null ? null : n.get(field);
        return v == null || v.isNull() || v.isObject() ? null : v.asString();
    }
}
