package com.marianciuc.nexifly.billing.settlement;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.marianciuc.nexifly.billing.settlement.SettlementDtos.PaymentInput;
import com.marianciuc.nexifly.commons.error.FieldViolation;

/**
 * Field rules of a new payment (spec §7.2, decision 9). Pure: the amount is validated as text by
 * {@link SettlementAmounts} (400), cash dates by the register's open period ({@code CashBook}); everything here is
 * 422 {@code PAYMENT_INPUT_INVALID} with one violation per field.
 */
public final class PaymentRules {

    public static final LocalDate MIN_DATE = LocalDate.of(2000, 1, 1);
    public static final int MAX_ALLOCATIONS = 50;
    public static final int DESCRIPTION_MAX = 500;
    public static final int PARTY_NAME_MAX = 255;
    public static final int BANK_REFERENCE_MAX = 128;
    private static final String CODE = SettlementErrors.PAYMENT_INPUT_INVALID;

    private PaymentRules() {
    }

    public static List<FieldViolation> check(PaymentInput in, LocalDate today) {
        List<FieldViolation> v = new ArrayList<>();
        if (in == null) {
            v.add(violation(null, "The request has no body"));
            return v;
        }
        PaymentDirection direction = parse(PaymentDirection.class, in.direction(), "direction", v);
        PaymentMethod method = parse(PaymentMethod.class, in.method(), "method", v);
        PaymentPurpose purpose = parse(PaymentPurpose.class, in.purpose(), "purpose", v);

        if (method == PaymentMethod.CASH && in.registerId() == null) {
            v.add(violation("registerId", "A cash payment needs a cash register"));
        } else if (method != null && method != PaymentMethod.CASH && in.registerId() != null) {
            v.add(violation("registerId", "Only a cash payment has a cash register"));
        }
        boolean transfer = method == PaymentMethod.BANK_TRANSFER;
        if (!transfer && method != null && in.bankReference() != null) {
            v.add(violation("bankReference", "Only a bank transfer has a bank reference"));
        } else if (tooLong(in.bankReference(), BANK_REFERENCE_MAX)) {
            v.add(violation("bankReference", "At most " + BANK_REFERENCE_MAX + " characters"));
        }
        if (!transfer && method != null && Boolean.TRUE.equals(in.splitPayment())) {
            v.add(violation("splitPayment", "Only a bank transfer can be a split payment (MPP)"));
        }

        if (purpose == PaymentPurpose.COUNTERPARTY && in.counterpartyId() == null) {
            v.add(violation("counterpartyId", "A counterparty payment needs a counterparty"));
        } else if (purpose != null && purpose != PaymentPurpose.COUNTERPARTY && in.counterpartyId() != null) {
            v.add(violation("counterpartyId", "Only a counterparty payment has a counterparty"));
        }
        if (purpose == PaymentPurpose.BANK_DEPOSIT || purpose == PaymentPurpose.BANK_WITHDRAWAL) {
            if (method != null && method != PaymentMethod.CASH) {
                v.add(violation("method", "A bank deposit or withdrawal is a cash document"));
            }
            PaymentDirection needed = purpose == PaymentPurpose.BANK_DEPOSIT ? PaymentDirection.OUT : PaymentDirection.IN;
            if (direction != null && direction != needed) {
                v.add(violation("purpose", purpose == PaymentPurpose.BANK_DEPOSIT
                        ? "A deposit to the bank is a KW (OUT)" : "A withdrawal from the bank is a KP (IN)"));
            }
        }
        // A counterparty payment needs a title only when nothing is allocated (§7.2); with rows or autoAllocate the
        // service checks again after planning (an automatic plan may find nothing).
        int rows = in.allocations() == null ? 0 : in.allocations().size();
        boolean allocating = rows > 0 || Boolean.TRUE.equals(in.autoAllocate());
        if ((purpose == PaymentPurpose.OTHER || purpose == PaymentPurpose.COUNTERPARTY && !allocating)
                && isBlank(in.description())) {
            v.add(violation("description", "A title (tytułem) is required"));
        } else if (tooLong(in.description(), DESCRIPTION_MAX)) {
            v.add(violation("description", "At most " + DESCRIPTION_MAX + " characters"));
        }
        if (tooLong(in.partyName(), PARTY_NAME_MAX)) {
            v.add(violation("partyName", "At most " + PARTY_NAME_MAX + " characters"));
        }

        if (in.date() == null) {
            v.add(violation("date", "A date is required"));
        } else if (method != null && method != PaymentMethod.CASH
                && (in.date().isBefore(MIN_DATE) || in.date().isAfter(today))) {
            v.add(violation("date", "The date must be between " + MIN_DATE + " and " + today));
        }

        if (rows > MAX_ALLOCATIONS) {
            v.add(violation("allocations", "At most " + MAX_ALLOCATIONS + " allocation rows"));
        }
        if (in.acknowledgedWarnings() != null && (in.acknowledgedWarnings().size() > PaymentWarnings.ALL.size() * 2
                || !in.acknowledgedWarnings().stream().allMatch(w -> w != null && PaymentWarnings.ALL.contains(w)))) {
            v.add(violation("acknowledgedWarnings", "Known warnings: " + PaymentWarnings.ALL));
        }
        return v;
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String raw, String field, List<FieldViolation> v) {
        Optional<E> value = raw == null ? Optional.empty()
                : java.util.Arrays.stream(type.getEnumConstants()).filter(e -> e.name().equals(raw)).findFirst();
        if (value.isEmpty()) {
            v.add(violation(field, "One of " + java.util.Arrays.toString(type.getEnumConstants())));
        }
        return value.orElse(null);
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static boolean tooLong(String s, int max) {
        return s != null && s.length() > max;
    }

    private static FieldViolation violation(String field, String message) {
        return new FieldViolation(field, CODE, message);
    }
}
