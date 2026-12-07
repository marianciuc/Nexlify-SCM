package com.marianciuc.nexifly.billing.direct;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.NotFoundException;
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
    /**
     * 409: KSeF accepted the invoice — it can only be corrected; or the invoice has
     * non-cancelled corrections, or it is a correction that is not the latest non-cancelled one of its original.
     */
    public static final String CANCEL_NOT_ALLOWED = "INVOICE_CANCEL_NOT_ALLOWED";
    /** 422: an advance without a positive amount (2 decimals) or without a payment date not after today. */
    public static final String ADVANCE_AMOUNT_INVALID = "INVOICE_ADVANCE_AMOUNT_INVALID";
    /**
     * 422: the order's advances would exceed its gross total, or an advance (issued, raised by a KOR_ZAL or sent
     * again) would exceed what is still to be invoiced on the order.
     */
    public static final String ADVANCE_EXCEEDS_ORDER = "INVOICE_ADVANCE_EXCEEDS_ORDER";
    /** 409: advances cover the order's whole gross; a VAT invoice would invoice it twice. */
    public static final String ORDER_COVERED_BY_ADVANCES = "INVOICE_ORDER_COVERED_BY_ADVANCES";
    /**
     * 409: this invoice, or one it references or builds on (an advance of the order, a KOR_ZAL of one, an earlier
     * correction of the same original), is still on its way to KSeF (PENDING or SENT).
     */
    public static final String KSEF_IN_PROGRESS = "INVOICE_KSEF_IN_PROGRESS";
    /**
     * 409: KSeF rejected an invoice this one would build on — an advance of the order or a KOR_ZAL of one (before a
     * VAT or settlement invoice), or an earlier correction of the same original (before a new correction): send it
     * again or cancel it first.
     */
    public static final String KSEF_UNRESOLVED = "INVOICE_KSEF_UNRESOLVED";
    /**
     * 409: this invoice cannot be corrected (a pro forma, a correction, a cancelled invoice, one KSeF rejected), or the
     * correction would take an advance below what settlement invoices already deducted from it.
     */
    public static final String NOT_CORRECTABLE = "INVOICE_NOT_CORRECTABLE";
    /** 422: a correction without a reason. */
    public static final String CORRECTION_REASON_REQUIRED = "INVOICE_CORRECTION_REASON_REQUIRED";
    /** 422: a correction that changes nothing. */
    public static final String CORRECTION_EMPTY = "INVOICE_CORRECTION_EMPTY";
    /** 422: a corrected quantity that is not a number, negative, above the current one or not whole base units. */
    public static final String CORRECTION_QUANTITY_INVALID = "INVOICE_CORRECTION_QUANTITY_INVALID";
    /** 422: a correction names a line the invoice does not have (or names it twice). */
    public static final String CORRECTION_LINE_UNKNOWN = "INVOICE_CORRECTION_LINE_UNKNOWN";
    /** 422: a VAT code other than 23, 8, 5, 0, ZW, NP, or a changed code on an advance line. */
    public static final String VAT_CODE_INVALID = "INVOICE_VAT_CODE_INVALID";
    /** 422: invoice settings with an unknown payment method or exemption kind, a kind without text or text without kind. */
    public static final String SETTINGS_INVALID = "INVOICE_SETTINGS_INVALID";
    /** 422: an invoice with a ZW line while the company's settings hold no exemption basis. */
    public static final String EXEMPTION_REASON_MISSING = "INVOICE_EXEMPTION_REASON_MISSING";
    /** 422: the FA(3) document of the invoice does not validate against the XSD; {@code errors} lists the violations. */
    public static final String XML_INVALID = "INVOICE_XML_INVALID";
    /** 422: the issuing company's profile lacks what an invoice needs (name, valid NIP, address, known country); {@code errors} name the fields. */
    public static final String SELLER_DATA_INVALID = "INVOICE_SELLER_DATA_INVALID";
    /** 422: the customer's data cannot go on an invoice (no name, malformed NIP, unknown country); {@code errors} name the fields. */
    public static final String BUYER_DATA_INVALID = "INVOICE_BUYER_DATA_INVALID";
    /** 404: a pro forma has no FA(3) document (it is not an invoice). */
    public static final String XML_NOT_AVAILABLE = "INVOICE_XML_NOT_AVAILABLE";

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

    /** An advance (or a retried one) above what is still to be invoiced on its order: same code as above. */
    static ValidationException advanceExceedsLeft(String amount, String left, String orderGross, String invoiced,
                                                  String advances) {
        return new ValidationException(ADVANCE_EXCEEDS_ORDER, "Advance " + amount + " exceeds what is left to invoice"
                + " on the order: " + left + " (order gross " + orderGross + ", invoiced outside advances " + invoiced
                + ", advances " + advances + ")");
    }

    /**
     * Cancelling a correction that lowered a VAT or settlement invoice would invoice {@code raise} again, but advances
     * took the room it freed: same code as an advance above what is left (review follow-up N1).
     */
    static ValidationException correctionCancelExceedsLeft(String number, String raise, String left, String orderGross,
                                                           String invoiced, String advances) {
        return new ValidationException(ADVANCE_EXCEEDS_ORDER, "Cancelling correction " + number + " would invoice "
                + raise + " again, but only " + left + " is left to invoice on the order (order gross " + orderGross
                + ", invoiced outside advances " + invoiced + ", advances " + advances
                + "); cancel or correct the advance first");
    }

    static ConflictException advanceReferenced() {
        return new ConflictException(CANCEL_NOT_ALLOWED,
                "A settlement invoice issued after this advance references it; cancel the settlement invoice first");
    }

    static ConflictException advanceRejected(String number) {
        return new ConflictException(KSEF_UNRESOLVED, "KSeF rejected advance invoice " + number
                + "; send it again or cancel it before invoicing this order");
    }

    static ConflictException advanceCorrectionRejected(String number) {
        return new ConflictException(KSEF_UNRESOLVED, "KSeF rejected correction " + number
                + " of an advance; send it again or cancel it before invoicing this order");
    }

    static ConflictException ksefInProgressAdvanceCorrection(String number) {
        return new ConflictException(KSEF_IN_PROGRESS, "Correction " + number
                + " of an advance is still being sent to KSeF; try again when KSeF has answered");
    }

    static ConflictException correctionRejected(String number) {
        return new ConflictException(KSEF_UNRESOLVED, "KSeF rejected correction " + number
                + " of this invoice; send it again or cancel it before correcting the invoice again");
    }

    static ConflictException ksefInProgressCorrection(String number) {
        return new ConflictException(KSEF_IN_PROGRESS, "Correction " + number
                + " of this invoice is still being sent to KSeF; correct it again when KSeF has answered");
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

    static ConflictException ksefInProgressCancel(String number) {
        return new ConflictException(KSEF_IN_PROGRESS, "Invoice " + number
                + " is still being sent to KSeF; it can be cancelled only if KSeF rejects it");
    }

    static ConflictException notCorrectable(String why) {
        return new ConflictException(NOT_CORRECTABLE, why);
    }

    static ConflictException ksefInProgressOriginal(String number) {
        return new ConflictException(KSEF_IN_PROGRESS, "Invoice " + number
                + " is still being sent to KSeF; correct it when KSeF has answered");
    }

    static ValidationException reasonRequired() {
        return new ValidationException(CORRECTION_REASON_REQUIRED, "A correction needs a reason");
    }

    static ValidationException reasonTooLong(int max) {
        return new ValidationException(CORRECTION_REASON_REQUIRED, "The reason of a correction is too long (at most "
                + max + " characters)");
    }

    static ValidationException correctionEmpty() {
        return new ValidationException(CORRECTION_EMPTY, "The correction changes nothing");
    }

    static ValidationException quantityInvalid(String why) {
        return new ValidationException(CORRECTION_QUANTITY_INVALID, why);
    }

    static ValidationException lineUnknown(Object lineId) {
        return new ValidationException(CORRECTION_LINE_UNKNOWN, "Line " + lineId
                + " is not a line of this invoice or is listed twice");
    }

    static ValidationException vatCodeInvalid(String why) {
        return new ValidationException(VAT_CODE_INVALID, why);
    }

    static ConflictException cancelNotLatestCorrection() {
        return new ConflictException(CANCEL_NOT_ALLOWED,
                "Only the latest correction of an invoice can be cancelled; cancel the later ones first");
    }

    static ConflictException hasCorrections() {
        return new ConflictException(CANCEL_NOT_ALLOWED, "The invoice has corrections; cancel them first");
    }

    static ConflictException cancelBelowDeducted(String code, String deducted) {
        return new ConflictException(CANCEL_NOT_ALLOWED, "Cancelling this correction would leave the advance at "
                + code + " % below the " + deducted + " that settlement invoices deducted from it");
    }

    static ValidationException settingsInvalid(String why) {
        return new ValidationException(SETTINGS_INVALID, why);
    }

    static ValidationException exemptionReasonMissing() {
        return new ValidationException(EXEMPTION_REASON_MISSING, "The invoice has a line exempt from VAT (ZW); set the "
                + "exemption basis in the invoice settings first");
    }

    /** At most this many violations are returned; the first ones name the cause. */
    static final int XML_VIOLATIONS_MAX = 20;

    static ValidationException xmlInvalid(java.util.List<String> violations) {
        java.util.List<FieldViolation> errors = violations.stream().limit(XML_VIOLATIONS_MAX)
                .map(v -> new FieldViolation("xml", XML_INVALID, v)).toList();
        return new ValidationException(XML_INVALID, "The invoice's FA(3) document does not validate against "
                + "the XSD (" + violations.size() + " violation(s)); fix the data it names and try again", errors);
    }

    static ValidationException sellerDataInvalid(java.util.List<FieldViolation> errors) {
        return new ValidationException(SELLER_DATA_INVALID, "The company's invoice details are incomplete", errors);
    }

    static ValidationException buyerDataInvalid(java.util.List<FieldViolation> errors) {
        return new ValidationException(BUYER_DATA_INVALID, "The customer's invoice details are incomplete", errors);
    }

    static NotFoundException xmlNotAvailable() {
        return new NotFoundException(XML_NOT_AVAILABLE, "A pro forma has no FA(3) document");
    }

    static DomainException unavailable(String what) {
        return new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE, what);
    }
}
