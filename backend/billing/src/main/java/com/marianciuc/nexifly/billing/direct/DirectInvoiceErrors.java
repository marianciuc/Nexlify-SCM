package com.marianciuc.nexifly.billing.direct;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.commons.error.ValidationException;
import org.springframework.http.HttpStatus;

/** Error codes of direct invoices (one HTTP status per code). */
public final class DirectInvoiceErrors {

    /** 409: the order has no issued quantity that is not invoiced yet. */
    public static final String NOTHING_TO_INVOICE = "INVOICE_NOTHING_TO_INVOICE";
    /** 409: the order's status does not allow this kind (PROFORMA outside DRAFT…ISSUED; DIRECT on DRAFT/CANCELLED). */
    public static final String ORDER_STATUS_INVALID = "INVOICE_ORDER_STATUS_INVALID";
    /** 422: a line to invoice has no price. */
    public static final String ORDER_PRICE_MISSING = "INVOICE_ORDER_PRICE_MISSING";
    /** 422: a kind that cannot be issued here. */
    public static final String KIND_INVALID = "INVOICE_KIND_INVALID";
    /** 422: payment method other than PRZELEW, GOTOWKA, KARTA. */
    public static final String PAYMENT_METHOD_INVALID = "INVOICE_PAYMENT_METHOD_INVALID";
    /** 409: KSeF holds the invoice (PENDING, SENT, ACCEPTED) — it can only be corrected. */
    public static final String CANCEL_NOT_ALLOWED = "INVOICE_CANCEL_NOT_ALLOWED";
    /** 422: an advance without a positive amount (2 decimals) or without a payment date not after today. */
    public static final String ADVANCE_AMOUNT_INVALID = "INVOICE_ADVANCE_AMOUNT_INVALID";
    /** 422: the order's advances would exceed its gross total. */
    public static final String ADVANCE_EXCEEDS_ORDER = "INVOICE_ADVANCE_EXCEEDS_ORDER";
    /** 409: advances cover the order's whole gross; a VAT invoice would invoice it twice. */
    public static final String ORDER_COVERED_BY_ADVANCES = "INVOICE_ORDER_COVERED_BY_ADVANCES";
    /** 409: an invoice this one references is still on its way to KSeF (PENDING or SENT). */
    public static final String KSEF_IN_PROGRESS = "INVOICE_KSEF_IN_PROGRESS";

    private DirectInvoiceErrors() {
    }

    static ConflictException nothingToInvoice() {
        return new ConflictException(NOTHING_TO_INVOICE, "Nothing issued is left to invoice on this order");
    }

    static ConflictException orderStatusInvalid(String kind, String status) {
        return new ConflictException(ORDER_STATUS_INVALID, kind + " cannot be issued for an order in status " + status);
    }

    static ValidationException priceMissing(int lineNo) {
        return new ValidationException(ORDER_PRICE_MISSING, "Order line " + lineNo + " has no price");
    }

    static ValidationException kindInvalid(String kind) {
        return new ValidationException(KIND_INVALID, "Invoice kind " + kind + " cannot be issued here");
    }

    static ValidationException paymentMethodInvalid(String method) {
        return new ValidationException(PAYMENT_METHOD_INVALID, "Payment method " + method
                + " is not one of PRZELEW, GOTOWKA, KARTA");
    }

    static ConflictException cancelNotAllowed(String ksefStatus) {
        return new ConflictException(CANCEL_NOT_ALLOWED, "Invoice is " + ksefStatus + " in KSeF; correct it instead");
    }

    static ConflictException advanceDeducted() {
        return new ConflictException(CANCEL_NOT_ALLOWED,
                "A settlement invoice deducts this advance; cancel the settlement invoice first");
    }

    static ValidationException advanceAmountInvalid(String why) {
        return new ValidationException(ADVANCE_AMOUNT_INVALID, why);
    }

    static ValidationException advanceExceedsOrder(String existing, String amount, String orderGross) {
        return new ValidationException(ADVANCE_EXCEEDS_ORDER, "Advances " + existing + " + " + amount
                + " exceed the order's gross " + orderGross);
    }

    static ValidationException orderWithoutValue() {
        return new ValidationException(ADVANCE_EXCEEDS_ORDER,
                "The order has no value to take an advance on (its gross total is 0.00)");
    }

    static ConflictException orderCoveredByAdvances() {
        return new ConflictException(ORDER_COVERED_BY_ADVANCES,
                "Advances cover the whole order; no further VAT invoice can be issued");
    }

    static ConflictException ksefInProgress(String number) {
        return new ConflictException(KSEF_IN_PROGRESS, "Advance invoice " + number
                + " is still being sent to KSeF; try again when KSeF has answered");
    }

    static DomainException unavailable(String what) {
        return new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE, what);
    }
}
