package com.marianciuc.nexifly.billing.settlement.payables;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import com.marianciuc.nexifly.billing.settlement.SettlementAmounts;
import com.marianciuc.nexifly.billing.settlement.SettlementErrors;
import com.marianciuc.nexifly.billing.settlement.payables.PurchaseInvoiceDtos.PurchaseCorrectionInput;
import com.marianciuc.nexifly.billing.settlement.payables.PurchaseInvoiceDtos.PurchaseInvoiceInput;
import com.marianciuc.nexifly.commons.error.FieldViolation;

/**
 * Field rules of a supplier invoice and of a supplier correction (spec §5.10, decision 9). Pure. Amounts are parsed as
 * text first ({@link SettlementAmounts#signed}: a bad format is 400 {@code VALIDATION_FAILED}); everything else is a
 * 422 {@code PURCHASE_INVOICE_INVALID} violation naming the field.
 */
public final class PurchaseInvoiceRules {

    public static final LocalDate MIN_DATE = LocalDate.of(2000, 1, 1);
    /** The latest due date accepted (a sanity bound; the due date may lie after today). */
    public static final LocalDate MAX_DUE = LocalDate.of(2100, 12, 31);
    public static final int DEFAULT_TERM_DAYS = 14;
    public static final int NUMBER_MAX = 64;
    public static final int KSEF_MAX = 64;
    public static final int NOTE_MAX = 500;
    public static final int REASON_MAX = 255;
    private static final String CODE = SettlementErrors.PURCHASE_INVOICE_INVALID;

    private PurchaseInvoiceRules() {
    }

    /** The three parsed amounts of an input (scale 2, either sign). */
    public record Money(BigDecimal net, BigDecimal vat, BigDecimal gross) {
    }

    /** Parses the three amounts as text; a bad format is 400, naming the field. */
    public static Money money(String net, String vat, String gross) {
        return new Money(SettlementAmounts.signed(net, "net"), SettlementAmounts.signed(vat, "vat"),
                SettlementAmounts.signed(gross, "gross"));
    }

    /** Violations of a new or edited invoice; amounts of a bad format throw 400 first. */
    public static List<FieldViolation> check(PurchaseInvoiceInput in, LocalDate today) {
        List<FieldViolation> v = new ArrayList<>();
        if (in == null) {
            v.add(violation(null, "The request has no body"));
            return v;
        }
        Money m = money(in.net(), in.vat(), in.gross());
        if (in.counterpartyId() == null) {
            v.add(violation("counterpartyId", "The supplier is required"));
        }
        number(in.number(), v, "number");
        if (in.ksefNumber() != null && in.ksefNumber().length() > KSEF_MAX) {
            v.add(violation("ksefNumber", "At most " + KSEF_MAX + " characters"));
        }
        if (in.note() != null && in.note().length() > NOTE_MAX) {
            v.add(violation("note", "At most " + NOTE_MAX + " characters"));
        }
        if (m.net().signum() < 0) {
            v.add(violation("net", "An invoice amount must not be negative; register a correction instead"));
        }
        if (m.vat().signum() < 0) {
            v.add(violation("vat", "An invoice amount must not be negative; register a correction instead"));
        }
        if (m.gross().signum() < 0) {
            v.add(violation("gross", "An invoice amount must not be negative; register a correction instead"));
        } else if (m.net().add(m.vat()).compareTo(m.gross()) != 0) {
            v.add(violation("gross", "net + vat must equal gross"));
        }
        issueDate(in.issueDate(), today, v);
        LocalDate issue = in.issueDate();
        if (in.receivedDate() != null) {
            if (in.receivedDate().isAfter(today) || issue != null && in.receivedDate().isBefore(issue)
                    || in.receivedDate().isBefore(MIN_DATE)) {
                v.add(violation("receivedDate", "The received date must be between the issue date and " + today));
            }
        }
        if (in.dueDate() != null) {
            if (in.dueDate().isBefore(MIN_DATE) || issue != null && in.dueDate().isBefore(issue)
                    || in.dueDate().isAfter(MAX_DUE)) {
                v.add(violation("dueDate", "The due date must be between the issue date and " + MAX_DUE));
            }
        }
        return v;
    }

    /** Violations of a supplier correction: signed amounts that add up and are not all zero, a reason. */
    public static List<FieldViolation> checkCorrection(PurchaseCorrectionInput in, LocalDate today) {
        List<FieldViolation> v = new ArrayList<>();
        if (in == null) {
            v.add(violation(null, "The request has no body"));
            return v;
        }
        Money m = money(in.net(), in.vat(), in.gross());
        number(in.number(), v, "number");
        issueDate(in.issueDate(), today, v);
        if (m.net().add(m.vat()).compareTo(m.gross()) != 0) {
            v.add(violation("gross", "net + vat must equal gross"));
        } else if (m.gross().signum() == 0) {
            v.add(violation("gross", "A correction that changes nothing is not registered"));
        }
        String reason = in.reason() == null ? "" : in.reason().trim();
        if (reason.isEmpty()) {
            v.add(violation("reason", "The reason is required"));
        } else if (reason.length() > REASON_MAX) {
            v.add(violation("reason", "At most " + REASON_MAX + " characters"));
        }
        return v;
    }

    /** Issue date plus the supplier's payment term, 14 days when it has none (or a negative one). */
    public static LocalDate defaultDue(LocalDate issue, Integer termDays) {
        return issue.plusDays(termDays == null || termDays < 0 ? DEFAULT_TERM_DAYS : termDays);
    }

    private static void number(String raw, List<FieldViolation> v, String field) {
        String n = raw == null ? "" : raw.trim();
        if (n.isEmpty() || n.length() > NUMBER_MAX) {
            v.add(violation(field, "1 to " + NUMBER_MAX + " characters"));
        }
    }

    private static void issueDate(LocalDate issue, LocalDate today, List<FieldViolation> v) {
        if (issue == null || issue.isBefore(MIN_DATE) || issue.isAfter(today)) {
            v.add(violation("issueDate", "The issue date must be between " + MIN_DATE + " and " + today));
        }
    }

    private static FieldViolation violation(String field, String message) {
        return new FieldViolation(field, CODE, message);
    }
}
