package com.marianciuc.nexifly.billing.payment;

import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.BillingErrors;
import com.marianciuc.nexifly.billing.payment.gateway.StripeWebhookVerifier;
import com.marianciuc.nexifly.commons.error.DomainException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Stripe webhook dispatch (vault 11 §4.2): verify → parse → exactly-once marker → effect per event type. */
class StripeWebhookServiceTest {

    private static final String SIG = "t=1,v1=abc";

    private final StripeWebhookVerifier verifier = mock(StripeWebhookVerifier.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final PaymentService payments = mock(PaymentService.class);
    private final RefundService refunds = mock(RefundService.class);
    private final StripeWebhookService service = new StripeWebhookService(verifier, JsonMapper.builder().build(), jdbc,
            payments, refunds, java.util.List.of());
    private final OrderPayment op = new OrderPayment();

    @BeforeEach
    void setUp() {
        op.setId(UUID.randomUUID());
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
    }

    @Test
    void paidCheckoutSessionSucceedsThePayment() {
        when(payments.findForGateway(op.getId().toString(), "cs_1", "pi_1")).thenReturn(Optional.of(op));

        StripeWebhookService.Result r = service.handle(session("evt_1", "checkout.session.completed", "paid"), SIG);

        assertThat(r).isEqualTo(StripeWebhookService.Result.PROCESSED);
        verify(verifier).verify(anyString(), eq(SIG));
        verify(payments).succeeded(op, "pi_1", null);
        verify(jdbc).update(anyString(), eq("evt_1"), eq("checkout.session.completed"), eq(op.getId()), anyString());
    }

    @Test
    void unpaidCompletedSessionIsProcessingUntilTheAsyncOutcome() {
        when(payments.findForGateway(any(), any(), any())).thenReturn(Optional.of(op));

        service.handle(session("evt_2", "checkout.session.completed", "unpaid"), SIG);
        service.handle(session("evt_3", "checkout.session.async_payment_succeeded", "paid"), SIG);
        service.handle(session("evt_4", "checkout.session.async_payment_failed", "unpaid"), SIG);
        service.handle(session("evt_5", "checkout.session.expired", "unpaid"), SIG);

        verify(payments).processing(op, "pi_1");
        verify(payments).succeeded(op, "pi_1", null);
        verify(payments).failed(op, "PAYMENT_FAILED", OrderPayment.FAILED);
        verify(payments).failed(op, "EXPIRED", OrderPayment.CANCELLED);
    }

    @Test
    void paymentIntentFailureUsesTheDeclineCodeElseTheErrorCode() {
        when(payments.findForGateway(op.getId().toString(), null, "pi_1")).thenReturn(Optional.of(op));

        service.handle(intentFailed("evt_6", "{\"decline_code\":\"insufficient_funds\",\"code\":\"card_declined\"}"), SIG);
        service.handle(intentFailed("evt_7", "{\"code\":\"expired_card\"}"), SIG);
        service.handle(intentFailed("evt_8", "{}"), SIG);

        verify(payments).failed(op, "INSUFFICIENT_FUNDS", OrderPayment.FAILED);
        verify(payments).failed(op, "EXPIRED_CARD", OrderPayment.FAILED);
        verify(payments).failed(op, "CARD_DECLINED", OrderPayment.FAILED);
    }

    @Test
    void chargeRefundedConfirmsOnlySucceededRefunds() {
        String payload = """
                {"id":"evt_9","type":"charge.refunded","data":{"object":{"id":"ch_1","refunds":{"data":[
                  {"id":"re_ok","status":"succeeded"},{"id":"re_wait","status":"pending"},{"status":"succeeded"}]}}}}""";

        assertThat(service.handle(payload, SIG)).isEqualTo(StripeWebhookService.Result.PROCESSED);

        verify(refunds).confirmStripeRefund("re_ok");
        verify(refunds, never()).confirmStripeRefund("re_wait");
        verify(payments, never()).findForGateway(any(), any(), any());
    }

    @Test
    void redeliveredEventIsADuplicateWithoutEffect() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0);
        when(payments.findForGateway(any(), any(), any())).thenReturn(Optional.of(op));

        assertThat(service.handle(session("evt_1", "checkout.session.completed", "paid"), SIG))
                .isEqualTo(StripeWebhookService.Result.DUPLICATE);
        verify(payments, never()).succeeded(any(), any(), any());
    }

    @Test
    void unknownTypesAndForeignSessionsAreIgnored() {
        when(payments.findForGateway(any(), any(), any())).thenReturn(Optional.empty());

        assertThat(service.handle("{\"id\":\"evt_10\",\"type\":\"customer.created\",\"data\":{\"object\":{}}}", SIG))
                .isEqualTo(StripeWebhookService.Result.IGNORED);
        assertThat(service.handle(session("evt_11", "checkout.session.completed", "paid"), SIG))
                .isEqualTo(StripeWebhookService.Result.IGNORED);
        verify(payments, never()).succeeded(any(), any(), any());
    }

    @Test
    void badSignatureUnreadableBodyAndNonEventsAre400() {
        doThrow(new DomainException(BillingErrors.WEBHOOK_SIGNATURE_INVALID, HttpStatus.BAD_REQUEST, "bad"))
                .when(verifier).verify("tampered", SIG);
        assertThatThrownBy(() -> service.handle("tampered", SIG)).isInstanceOf(DomainException.class);

        assertThatThrownBy(() -> service.handle("{not json", SIG))
                .isInstanceOfSatisfying(DomainException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(BillingErrors.WEBHOOK_SIGNATURE_INVALID);
                    assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getDetail()).isEqualTo("Unreadable event");
                });
        assertThatThrownBy(() -> service.handle("{\"type\":\"checkout.session.completed\"}", SIG))
                .isInstanceOfSatisfying(DomainException.class, e -> assertThat(e.getDetail()).isEqualTo("Not a Stripe event"));
        assertThatThrownBy(() -> service.handle("{\"id\":{\"nested\":1},\"type\":\"x\"}", SIG))
                .isInstanceOf(DomainException.class);
        verifyNoInteractions(jdbc, payments, refunds);
    }

    private String session(String eventId, String type, String paymentStatus) {
        return """
                {"id":"%s","type":"%s","data":{"object":{"id":"cs_1","payment_intent":"pi_1","payment_status":"%s",
                  "metadata":{"paymentId":"%s"}}}}""".formatted(eventId, type, paymentStatus, op.getId());
    }

    private String intentFailed(String eventId, String lastError) {
        return """
                {"id":"%s","type":"payment_intent.payment_failed","data":{"object":{"id":"pi_1",
                  "metadata":{"paymentId":"%s"},"last_payment_error":%s}}}""".formatted(eventId, op.getId(), lastError);
    }
}
