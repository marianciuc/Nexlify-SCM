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

    static DomainException unavailable(String what) {
        return new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE, what);
    }
}
