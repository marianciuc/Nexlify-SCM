package com.marianciuc.nexifly.billing.common;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import org.springframework.http.HttpStatus;

/** Billing error codes ({@code BILLING_*}, plus the codes the frontend already branches on). */
public final class BillingErrors {

    /** 422; {@code detail} = current balance (the UI shows it). */
    public static final String PAYMENT_AMOUNT_EXCEEDS_BALANCE = "PAYMENT_AMOUNT_EXCEEDS_BALANCE";
    public static final String INVOICE_NOT_PAYABLE = "INVOICE_NOT_PAYABLE";
    public static final String INVOICE_INVALID_TRANSITION = "INVOICE_INVALID_TRANSITION";
    public static final String PAYMENT_DUPLICATE_REFERENCE = "PAYMENT_DUPLICATE_REFERENCE";
    public static final String PAYMENT_GATEWAY_ERROR = "PAYMENT_GATEWAY_ERROR";
    public static final String WEBHOOK_SIGNATURE_INVALID = "BILLING_WEBHOOK_SIGNATURE_INVALID";
    public static final String COMMISSION_RATE_OUT_OF_RANGE = "COMMISSION_RATE_OUT_OF_RANGE";
    public static final String COMMISSION_RATE_DATE_IN_PAST = "COMMISSION_RATE_DATE_IN_PAST";
    public static final String TRANSFER_ALREADY_ASSIGNED = "TRANSFER_ALREADY_ASSIGNED";
    public static final String REFUND_ALREADY_EXECUTED = "REFUND_ALREADY_EXECUTED";
    /** 409: the PDF of pro forma, advance and direct invoices is produced by the direct-invoice module, not by this renderer. */
    public static final String INVOICE_PDF_NOT_AVAILABLE = "INVOICE_PDF_NOT_AVAILABLE";
    public static final String SIMULATION_DISABLED = "BILLING_SIMULATION_DISABLED";
    /** WS-8: 404, the company has no connected account yet. */
    public static final String CONNECT_ACCOUNT_NOT_FOUND = "CONNECT_ACCOUNT_NOT_FOUND";
    /** WS-8: 409, the account was created with another payment provider (fake vs stripe). */
    public static final String CONNECT_ACCOUNT_GATEWAY_MISMATCH = "CONNECT_ACCOUNT_GATEWAY_MISMATCH";
    /** WS-8: 404, plan checkout of another company / unknown. */
    public static final String SUBSCRIPTION_CHECKOUT_NOT_FOUND = "SUBSCRIPTION_CHECKOUT_NOT_FOUND";
    /** WS-8: 409, the plan checkout is not open (already paid / expired). */
    public static final String SUBSCRIPTION_CHECKOUT_CLOSED = "SUBSCRIPTION_CHECKOUT_CLOSED";
    /** WS-8 financing: 404, unknown agreement or order of another company. */
    public static final String FINANCING_AGREEMENT_NOT_FOUND = "FINANCING_AGREEMENT_NOT_FOUND";
    /** WS-8 financing: 422, the partner declined (limit, overdue agreement, nothing to finance). */
    public static final String FINANCING_DECLINED = "FINANCING_DECLINED";
    /** WS-8 financing: 404, deferred payment is switched off (no simulated/real partner enabled). */
    public static final String FINANCING_DISABLED = "FINANCING_DISABLED";
    /** WS-8 financing: 409, the agreement is not in a state that allows the action. */
    public static final String FINANCING_INVALID_STATE = "FINANCING_INVALID_STATE";

    private BillingErrors() {
    }

    public static ValidationException exceedsBalance(java.math.BigDecimal balance) {
        return new ValidationException(PAYMENT_AMOUNT_EXCEEDS_BALANCE, Amounts.str(balance));
    }

    public static ConflictException notPayable(String detail) {
        return new ConflictException(INVOICE_NOT_PAYABLE, detail);
    }

    public static DomainException gateway(String detail) {
        return new DomainException(PAYMENT_GATEWAY_ERROR, HttpStatus.BAD_GATEWAY, detail);
    }
}
