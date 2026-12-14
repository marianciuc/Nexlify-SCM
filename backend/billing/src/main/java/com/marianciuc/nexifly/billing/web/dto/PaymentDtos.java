package com.marianciuc.nexifly.billing.web.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** {@code frontend/src/api/billing/payments-types.ts} and {@code seller-finance.ts}. */
public final class PaymentDtos {

    private PaymentDtos() {
    }

    /**
     * {@code OrderPayment}. Optional TS fields ({@code cardLast4?}, {@code completedAt?}, {@code failureCode?}) are
     * omitted when absent. {@code checkoutUrl} is an extra (not in the TS type yet): the Stripe Checkout page, or
     * the frontend's simulated page with the fake gateway.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record OrderPayment(String id, String orderId, String orderNumber, String sellerName, String amount,
                               String method, String status, boolean partial, String invoiceNumber, String payerEmail,
                               String cardLast4, String createdAt, String completedAt, String failureCode,
                               String checkoutUrl) {
    }

    /** {@code CreatePaymentInput}. */
    public record CreatePaymentInput(String orderId,
                                     @NotBlank @Pattern(regexp = "-?\\d+(\\.\\d{1,2})?") String amount,
                                     @NotBlank @Pattern(regexp = "card|p24|blik|transfer") String method) {
    }

    /** Fake gateway only: outcome chosen on the simulated checkout page ({@code StripeOutcome}). */
    public record SimulatePaymentInput(@NotBlank @Pattern(regexp = "success|failed|cancelled") String outcome,
                                       @Pattern(regexp = "\\d{4}") String cardLast4) {
    }

    /** {@code RegisterTransferInput}. */
    public record RegisterTransferInput(String invoiceId,
                                        @NotBlank @Pattern(regexp = "-?\\d+(\\.\\d{1,2})?") String amount,
                                        @NotBlank String bookedAt,
                                        @NotBlank String reference) {
    }

    /** {@code SellerPayment}: method STRIPE|TRANSFER|CORRECTION. */
    public record SellerPayment(String id, String invoiceNumber, String buyer, String amount, String method,
                                String bookedAt, String reference) {
    }
}
