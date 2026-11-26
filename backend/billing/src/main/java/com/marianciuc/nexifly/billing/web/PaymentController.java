package com.marianciuc.nexifly.billing.web;

import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.payment.OrderPayment;
import com.marianciuc.nexifly.billing.payment.PaymentService;
import com.marianciuc.nexifly.billing.web.dto.PaymentDtos;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Order payment (DLG-108, SCR-111/112). {@code POST /api/v1/orders/{orderId}/payments} lives in billing (payments
 * are billing-owned); the gateway must route this exact pattern to billing ahead of {@code /api/v1/orders/**}.
 */
@RestController
@RequiredArgsConstructor
public class PaymentController {

    private final PaymentService payments;

    @PostMapping("/api/v1/orders/{orderId}/payments")
    @PreAuthorize("hasAnyRole('PURCHASER','COMPANY_ADMIN','COMPANY_FINANCE')")
    public ResponseEntity<PaymentDtos.OrderPayment> create(@PathVariable String orderId,
                                                           @Valid @RequestBody PaymentDtos.CreatePaymentInput input,
                                                           @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
                                                           @RequestHeader(value = "X-User-Email", required = false) String email) {
        PaymentService.Created created = payments.createOrderPayment(orderId, Amounts.parse(input.amount(), "amount"),
                input.method(), idempotencyKey, email);
        return ResponseEntity.status(created.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
                .body(toDto(created.payment()));
    }

    /** Polled by SCR-112 until a terminal status. */
    @GetMapping("/api/v1/payments/{paymentId}")
    public PaymentDtos.OrderPayment get(@PathVariable UUID paymentId) {
        return toDto(payments.get(paymentId));
    }

    /** FAKE gateway only (local profile): outcome of the simulated Stripe page; 404 with a real gateway. */
    @PostMapping("/api/v1/payments/{paymentId}/simulate")
    public PaymentDtos.OrderPayment simulate(@PathVariable UUID paymentId,
                                             @Valid @RequestBody PaymentDtos.SimulatePaymentInput input) {
        payments.simulate(paymentId, input.outcome(), input.cardLast4());
        return toDto(payments.get(paymentId));
    }

    private PaymentDtos.OrderPayment toDto(OrderPayment op) {
        return new PaymentDtos.OrderPayment(op.getId().toString(), op.getOrderId().toString(), op.getOrderNumber(),
                op.getSellerName(), Amounts.str(op.getAmount()), op.getMethod(), op.getStatus(), op.isPartial(),
                payments.invoiceNumberOf(op), op.getPayerEmail(), op.getCardLast4(), op.getCreatedAt().toString(),
                op.getCompletedAt() == null ? null : op.getCompletedAt().toString(), op.getFailureCode(),
                op.getCheckoutUrl());
    }
}
