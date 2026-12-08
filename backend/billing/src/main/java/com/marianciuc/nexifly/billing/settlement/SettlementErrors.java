package com.marianciuc.nexifly.billing.settlement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;

/** Error codes of the settlement module; each is added by the task that throws it (one HTTP status per code). */
public final class SettlementErrors {

    /** 409: another register of the company has this code. */
    public static final String CASH_REGISTER_CODE_TAKEN = "CASH_REGISTER_CODE_TAKEN";
    /** 409: a register's code cannot change (it is part of its document numbers). */
    public static final String CASH_REGISTER_CODE_IMMUTABLE = "CASH_REGISTER_CODE_IMMUTABLE";
    /** 422: code, name, opening balance, opening date or note break the register rules; {@code errors} name them. */
    public static final String CASH_REGISTER_INVALID = "CASH_REGISTER_INVALID";
    /** 409: the opening balance or date of a register that already has documents or reports. */
    public static final String CASH_REGISTER_OPENING_LOCKED = "CASH_REGISTER_OPENING_LOCKED";
    /** 409: the register is archived (no documents, no edits). */
    public static final String CASH_REGISTER_ARCHIVED = "CASH_REGISTER_ARCHIVED";
    /** 409: archiving a register whose balance is not zero. */
    public static final String CASH_REGISTER_HAS_BALANCE = "CASH_REGISTER_HAS_BALANCE";
    /** 409: archiving a register with documents in its open period or a reopened report. */
    public static final String CASH_REGISTER_PERIOD_OPEN = "CASH_REGISTER_PERIOD_OPEN";
    /** 422: a cash document dated after today or before the register's opening date. */
    public static final String CASH_DATE_INVALID = "CASH_DATE_INVALID";
    /** 409: a cash document dated inside a closed cash report. */
    public static final String CASH_DATE_IN_CLOSED_PERIOD = "CASH_DATE_IN_CLOSED_PERIOD";
    /** 409: the register would end some day below zero; the detail names the day and its balance. */
    public static final String CASH_INSUFFICIENT_FUNDS = "CASH_INSUFFICIENT_FUNDS";
    /** 409: cancelling a cash document of a closed period (storno it instead). */
    public static final String CASH_CANCEL_NOT_ALLOWED = "CASH_CANCEL_NOT_ALLOWED";
    /** 422: the payment's fields do not fit together; {@code errors} name them. */
    public static final String PAYMENT_INPUT_INVALID = "PAYMENT_INPUT_INVALID";
    /** 422: inventory does not know (or archived) the counterparty of the company. */
    public static final String PAYMENT_COUNTERPARTY_UNKNOWN = "PAYMENT_COUNTERPARTY_UNKNOWN";
    /** 422: the payment raises warnings the request did not acknowledge; property {@code warnings} lists them. */
    public static final String PAYMENT_WARNINGS_NOT_ACKNOWLEDGED = "PAYMENT_WARNINGS_NOT_ACKNOWLEDGED";
    /** 409: a posted payment of the company already has this bank reference. */
    public static final String PAYMENT_DUPLICATE_REFERENCE = "PAYMENT_DUPLICATE_REFERENCE";
    /** 409: the payment is cancelled. */
    public static final String PAYMENT_NOT_POSTED = "PAYMENT_NOT_POSTED";
    /** 422: the allocation's payment or target does not fit (kind, status, company, counterparty, direction). */
    public static final String ALLOCATION_TARGET_INVALID = "ALLOCATION_TARGET_INVALID";
    /** 409: the allocation is more than the payment's unallocated amount. */
    public static final String ALLOCATION_EXCEEDS_PAYMENT = "ALLOCATION_EXCEEDS_PAYMENT";
    /** 409: the allocation is more than the target still accepts (open invoice amount, unallocated counter-payment). */
    public static final String ALLOCATION_EXCEEDS_OPEN = "ALLOCATION_EXCEEDS_OPEN";
    /** 409: the allocation was released already. */
    public static final String ALLOCATION_ALREADY_RELEASED = "ALLOCATION_ALREADY_RELEASED";
    /** 409: the allocation cannot be released by hand (the pair of a storno: cancel the storno document instead). */
    public static final String ALLOCATION_NOT_RELEASABLE = "ALLOCATION_NOT_RELEASABLE";
    /** 409: storno of a document in the open period (cancel it), a second storno, a storno of a storno, not cash. */
    public static final String CASH_STORNO_NOT_ALLOWED = "CASH_STORNO_NOT_ALLOWED";
    /** 422: a report's {@code periodTo} outside the register's open period {@code [openFrom, today]}. */
    public static final String CASH_REPORT_PERIOD_INVALID = "CASH_REPORT_PERIOD_INVALID";
    /** 409: reopening a report that is not the register's latest closed one. */
    public static final String CASH_REPORT_NOT_LATEST = "CASH_REPORT_NOT_LATEST";
    /** 422: supplier invoice amounts, dates or text; not a supplier; a purchase order that is unknown or another supplier's. */
    public static final String PURCHASE_INVOICE_INVALID = "PURCHASE_INVOICE_INVALID";
    /** 409: another registered document of the supplier has this number. */
    public static final String PURCHASE_INVOICE_DUPLICATE = "PURCHASE_INVOICE_DUPLICATE";
    /** 409: amounts or MPP of a supplier invoice that has live allocations. */
    public static final String PURCHASE_INVOICE_HAS_ALLOCATIONS = "PURCHASE_INVOICE_HAS_ALLOCATIONS";
    /** 409: an action on a cancelled supplier invoice. */
    public static final String PURCHASE_INVOICE_NOT_REGISTERED = "PURCHASE_INVOICE_NOT_REGISTERED";

    /** 404: a payment without a printable document (only cash documents, KP and KW, have a PDF). */
    public static final String PAYMENT_PDF_NOT_AVAILABLE = "PAYMENT_PDF_NOT_AVAILABLE";
    /** 409: a payment demand for a counterparty that owes no overdue direct sales invoice today. */
    public static final String SETTLEMENT_NOTHING_OVERDUE = "SETTLEMENT_NOTHING_OVERDUE";

    /** 409: more overdue invoices than one payment demand can list; settle or split them first. */
    public static final String SETTLEMENT_DEMAND_TOO_LARGE = "SETTLEMENT_DEMAND_TOO_LARGE";

    private SettlementErrors() {
    }

    public static ConflictException registerCodeTaken(String code) {
        return new ConflictException(CASH_REGISTER_CODE_TAKEN, "Cash register code " + code + " is already used");
    }

    public static ConflictException registerCodeImmutable(String code) {
        return new ConflictException(CASH_REGISTER_CODE_IMMUTABLE, "The code of cash register " + code
                + " cannot change; create a new register instead");
    }

    public static ValidationException registerInvalid(List<FieldViolation> errors) {
        return new ValidationException(CASH_REGISTER_INVALID, "The cash register data is invalid", errors);
    }

    public static ConflictException registerOpeningLocked(String code) {
        return new ConflictException(CASH_REGISTER_OPENING_LOCKED, "Cash register " + code
                + " has documents or reports; its opening date and balance cannot change");
    }

    public static ConflictException registerArchived(String code) {
        return new ConflictException(CASH_REGISTER_ARCHIVED, "Cash register " + code + " is archived");
    }

    public static ConflictException registerHasBalance(String code, BigDecimal balance) {
        return new ConflictException(CASH_REGISTER_HAS_BALANCE, "Cash register " + code + " holds "
                + Amounts.str(balance) + "; only an empty register can be archived");
    }

    public static ConflictException registerPeriodOpen(String code) {
        return new ConflictException(CASH_REGISTER_PERIOD_OPEN, "Cash register " + code
                + " has documents in its open period; close the cash report first");
    }

    public static ValidationException cashDateInvalid(LocalDate date, LocalDate openingDate, LocalDate today) {
        return new ValidationException(CASH_DATE_INVALID, "Date " + date + " is outside " + openingDate + " .. " + today);
    }

    public static ConflictException cashDateInClosedPeriod(LocalDate date, LocalDate openFrom) {
        return new ConflictException(CASH_DATE_IN_CLOSED_PERIOD, "Date " + date
                + " is in a closed cash report; the open period starts on " + openFrom);
    }

    public static ConflictException insufficientFunds(String code, LocalDate day, BigDecimal balance) {
        return new ConflictException(CASH_INSUFFICIENT_FUNDS, "Cash register " + code + " would end " + day
                + " with " + Amounts.str(balance));
    }

    public static ConflictException cashCancelNotAllowed(String number) {
        return new ConflictException(CASH_CANCEL_NOT_ALLOWED, "Document " + number
                + " is in a closed cash report; use storno instead");
    }

    public static ConflictException cashCancelReversed(String number, String stornoNumber) {
        return new ConflictException(CASH_CANCEL_NOT_ALLOWED, "Document " + number + " is reversed by " + stornoNumber
                + "; cancel the storno first");
    }

    public static ValidationException paymentInputInvalid(List<FieldViolation> errors) {
        return new ValidationException(PAYMENT_INPUT_INVALID, "The payment fields do not fit together", errors);
    }

    public static ValidationException counterpartyUnknown(String why) {
        return new ValidationException(PAYMENT_COUNTERPARTY_UNKNOWN, why);
    }

    public static DomainException warningsNotAcknowledged(Collection<String> warnings) {
        return new ValidationException(PAYMENT_WARNINGS_NOT_ACKNOWLEDGED, "Confirm the warnings " + warnings
                + " and send the payment again").withProperty("warnings", List.copyOf(warnings));
    }

    public static ConflictException duplicateReference(String reference) {
        return new ConflictException(PAYMENT_DUPLICATE_REFERENCE, "A posted payment with bank reference " + reference
                + " already exists");
    }

    public static ConflictException notPosted(String number) {
        return new ConflictException(PAYMENT_NOT_POSTED, "Payment " + number + " is cancelled");
    }

    public static ValidationException allocationTargetInvalid(String why) {
        return new ValidationException(ALLOCATION_TARGET_INVALID, why);
    }

    public static ConflictException allocationExceedsPayment(String number, BigDecimal amount, BigDecimal unallocated) {
        return new ConflictException(ALLOCATION_EXCEEDS_PAYMENT, "Payment " + number + " has " + Amounts.str(unallocated)
                + " unallocated; " + Amounts.str(amount) + " cannot be allocated");
    }

    public static ConflictException allocationExceedsOpen(String target, BigDecimal amount, BigDecimal room) {
        return new ConflictException(ALLOCATION_EXCEEDS_OPEN, target + " accepts at most " + Amounts.str(room) + "; "
                + Amounts.str(amount) + " cannot be allocated");
    }

    public static ConflictException allocationAlreadyReleased(java.util.UUID id) {
        return new ConflictException(ALLOCATION_ALREADY_RELEASED, "Allocation " + id + " is already released");
    }

    public static ConflictException allocationNotReleasable(java.util.UUID id) {
        return new ConflictException(ALLOCATION_NOT_RELEASABLE, "Allocation " + id
                + " belongs to a storno pair and cannot be released by hand");
    }

    public static ConflictException stornoNotAllowed(String number, String why) {
        return new ConflictException(CASH_STORNO_NOT_ALLOWED, "Document " + number + " cannot be reversed: " + why);
    }

    public static ValidationException reportPeriodInvalid(LocalDate periodTo, LocalDate openFrom, LocalDate today) {
        return new ValidationException(CASH_REPORT_PERIOD_INVALID, "The report can end on a day from " + openFrom
                + " to " + today + ", not " + periodTo);
    }

    public static ConflictException reportNotLatest(String number, String why) {
        return new ConflictException(CASH_REPORT_NOT_LATEST, "Cash report " + number + " cannot be reopened: " + why);
    }

    public static ValidationException purchaseInvoiceInvalid(List<FieldViolation> errors) {
        return new ValidationException(PURCHASE_INVOICE_INVALID, "The supplier invoice data is invalid", errors);
    }

    public static ValidationException purchaseInvoiceInvalid(String field, String why) {
        return purchaseInvoiceInvalid(List.of(new FieldViolation(field, PURCHASE_INVOICE_INVALID, why)));
    }

    public static ConflictException purchaseInvoiceDuplicate(String number) {
        return new ConflictException(PURCHASE_INVOICE_DUPLICATE, "The supplier already has a registered document "
                + number);
    }

    public static ConflictException purchaseInvoiceHasAllocations(String number) {
        return new ConflictException(PURCHASE_INVOICE_HAS_ALLOCATIONS, "Supplier invoice " + number
                + " has live payments; release them before changing its amounts or MPP");
    }

    public static ConflictException purchaseInvoiceNotRegistered(String number) {
        return new ConflictException(PURCHASE_INVOICE_NOT_REGISTERED, "Supplier invoice " + number + " is cancelled");
    }

    public static NotFoundException paymentPdfNotAvailable(String number) {
        return new NotFoundException(PAYMENT_PDF_NOT_AVAILABLE, "Payment " + number
                + " is not a cash document; only KP and KW have a PDF");
    }

    public static ConflictException nothingOverdue() {
        return new ConflictException(SETTLEMENT_NOTHING_OVERDUE, "The counterparty has no overdue sales invoice today");
    }

    public static ConflictException demandTooLarge(int max) {
        return new ConflictException(SETTLEMENT_DEMAND_TOO_LARGE, "The counterparty has more than " + max
                + " overdue invoices; a payment demand lists at most " + max);
    }
}
