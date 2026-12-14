package com.marianciuc.nexifly.billing.settlement;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.settlement.SettlementDtos.AllocationInput;
import com.marianciuc.nexifly.billing.settlement.SettlementDtos.PaymentInput;
import com.marianciuc.nexifly.commons.error.FieldViolation;
import org.junit.jupiter.api.Test;

class PaymentRulesTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 7);
    private static final UUID REGISTER = UUID.randomUUID();
    private static final UUID PARTY = UUID.randomUUID();

    /** A mutable copy of the record's fields, so each test changes one thing. */
    private static final class In {
        String direction = "IN";
        String method = "CASH";
        String purpose = "COUNTERPARTY";
        String amount = "100.00";
        LocalDate date = TODAY;
        UUID registerId = REGISTER;
        UUID counterpartyId = PARTY;
        String partyName;
        String description = "Zapłata";
        String bankReference;
        Boolean splitPayment;
        List<AllocationInput> allocations;
        Boolean autoAllocate;
        List<String> acknowledgedWarnings;

        PaymentInput build() {
            return new PaymentInput(direction, method, purpose, amount, date, registerId, counterpartyId, partyName,
                    description, bankReference, splitPayment, allocations, autoAllocate, acknowledgedWarnings);
        }

        In transfer() {
            method = "BANK_TRANSFER";
            registerId = null;
            return this;
        }
    }

    private static List<String> fields(In in) {
        return PaymentRules.check(in.build(), TODAY).stream().map(FieldViolation::field).toList();
    }

    @Test
    void validInputsPass() {
        assertThat(fields(new In())).isEmpty();
        In t = new In().transfer();
        t.bankReference = "REF-1";
        t.splitPayment = true;
        assertThat(fields(t)).isEmpty();
        In other = new In();
        other.purpose = "OTHER";
        other.counterpartyId = null;
        other.partyName = "Jan Kowalski";
        assertThat(fields(other)).isEmpty();
        In ack = new In();
        ack.acknowledgedWarnings = List.of("CASH_LIMIT", "SPLIT_PAYMENT");
        assertThat(fields(ack)).isEmpty();
    }

    @Test
    void registerRequiredForCashForbiddenOtherwise() {
        In cash = new In();
        cash.registerId = null;
        assertThat(fields(cash)).containsExactly("registerId");
        In card = new In();
        card.method = "CARD";
        assertThat(fields(card)).containsExactly("registerId");
        card.registerId = null;
        assertThat(fields(card)).isEmpty();
    }

    @Test
    void bankReferenceAndSplitOnlyForTransfer() {
        In cash = new In();
        cash.bankReference = "REF";
        cash.splitPayment = true;
        assertThat(fields(cash)).containsExactlyInAnyOrder("bankReference", "splitPayment");
        In falseSplit = new In();
        falseSplit.splitPayment = false;
        assertThat(fields(falseSplit)).isEmpty();
        In longRef = new In().transfer();
        longRef.bankReference = "R".repeat(129);
        assertThat(fields(longRef)).containsExactly("bankReference");
    }

    @Test
    void counterpartyOnlyForCounterpartyPurpose() {
        In missing = new In();
        missing.counterpartyId = null;
        assertThat(fields(missing)).containsExactly("counterpartyId");
        In extra = new In();
        extra.purpose = "OTHER";
        assertThat(fields(extra)).containsExactly("counterpartyId");
    }

    @Test
    void depositOnlyKwWithdrawalOnlyKp() {
        In deposit = new In();
        deposit.purpose = "BANK_DEPOSIT";
        deposit.counterpartyId = null;
        assertThat(fields(deposit)).containsExactly("purpose");
        deposit.direction = "OUT";
        assertThat(fields(deposit)).isEmpty();
        In withdrawal = new In();
        withdrawal.purpose = "BANK_WITHDRAWAL";
        withdrawal.counterpartyId = null;
        withdrawal.direction = "OUT";
        assertThat(fields(withdrawal)).containsExactly("purpose");
        withdrawal.direction = "IN";
        assertThat(fields(withdrawal)).isEmpty();
    }

    @Test
    void bankOperationsOnlyCash() {
        In deposit = new In().transfer();
        deposit.purpose = "BANK_DEPOSIT";
        deposit.direction = "OUT";
        deposit.counterpartyId = null;
        assertThat(fields(deposit)).containsExactly("method");
    }

    @Test
    void otherNeedsDescription() {
        In other = new In();
        other.purpose = "OTHER";
        other.counterpartyId = null;
        other.description = "   ";
        assertThat(fields(other)).containsExactly("description");
        In party = new In();
        party.description = null; // a counterparty payment without any allocation needs a title too
        assertThat(fields(party)).containsExactly("description");
        party.autoAllocate = true; // with allocations the title is optional ("Zapłata za ..."); the service re-checks
        assertThat(fields(party)).isEmpty();               // when the automatic plan finds nothing
        In rows = new In();
        rows.description = null;
        rows.allocations = List.of(new AllocationInput("SALES_INVOICE", UUID.randomUUID(), "1.00"));
        assertThat(fields(rows)).isEmpty();
        In tooLong = new In();
        tooLong.description = "x".repeat(501);
        tooLong.partyName = "y".repeat(256);
        assertThat(fields(tooLong)).containsExactlyInAnyOrder("description", "partyName");
    }

    @Test
    void futureOrPre2000BankDateRefused() {
        In future = new In().transfer();
        future.date = TODAY.plusDays(1);
        assertThat(fields(future)).containsExactly("date");
        In old = new In().transfer();
        old.date = LocalDate.of(1999, 12, 31);
        assertThat(fields(old)).containsExactly("date");
        In first = new In().transfer();
        first.date = LocalDate.of(2000, 1, 1);
        assertThat(fields(first)).isEmpty();
        In missing = new In().transfer();
        missing.date = null;
        assertThat(fields(missing)).containsExactly("date");
        // cash dates are judged by the register's open period (CashBook), not here
        In cash = new In();
        cash.date = LocalDate.of(1, 1, 1);
        assertThat(fields(cash)).isEmpty();
    }

    @Test
    void fiftyOneAllocationRowsRefused() {
        In in = new In();
        List<AllocationInput> rows = new ArrayList<>();
        for (int i = 0; i < 51; i++) {
            rows.add(new AllocationInput("SALES_INVOICE", UUID.randomUUID(), "1.00"));
        }
        in.allocations = rows;
        List<FieldViolation> v = PaymentRules.check(in.build(), TODAY);
        assertThat(v).extracting(FieldViolation::field).containsExactly("allocations");
        assertThat(v.getFirst().message()).contains("50");
        In fifty = new In();
        fifty.allocations = rows.subList(0, 50);
        assertThat(fields(fifty)).isEmpty();
        In auto = new In();
        auto.autoAllocate = true; // allocation on registration is allowed (Task 5); "both" is the service's 422
        assertThat(fields(auto)).isEmpty();
    }

    @Test
    void unknownWarningValueRefused() {
        In in = new In();
        in.acknowledgedWarnings = List.of("CASH_LIMIT", "WHATEVER");
        assertThat(fields(in)).containsExactly("acknowledgedWarnings");
        in.acknowledgedWarnings = java.util.Arrays.asList("CASH_LIMIT", null); // [null] must not be a 500
        assertThat(fields(in)).containsExactly("acknowledgedWarnings");
        in.acknowledgedWarnings = java.util.Arrays.asList((String) null);
        assertThat(fields(in)).containsExactly("acknowledgedWarnings");
    }

    @Test
    void unknownOrMissingEnumsRefused() {
        In in = new In();
        in.direction = "SIDEWAYS";
        in.method = null;
        in.purpose = "cash";
        assertThat(fields(in)).contains("direction", "method", "purpose");
        assertThat(PaymentRules.check(null, TODAY)).isNotEmpty();
    }
}
