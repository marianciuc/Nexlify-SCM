package com.marianciuc.nexifly.billing.settlement.payables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.settlement.payables.PurchaseInvoiceDtos.PurchaseCorrectionInput;
import com.marianciuc.nexifly.billing.settlement.payables.PurchaseInvoiceDtos.PurchaseInvoiceInput;
import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.FieldViolation;
import org.junit.jupiter.api.Test;

class PurchaseInvoiceRulesTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 7);
    private static final UUID SUPPLIER = UUID.randomUUID();

    /** A mutable copy of the record's fields, so each test changes one thing. */
    private static final class In {
        String number = "FV/17/2026";
        String ksefNumber;
        LocalDate issueDate = TODAY.minusDays(3);
        LocalDate receivedDate;
        LocalDate dueDate;
        String net = "4000.00";
        String vat = "920.00";
        String gross = "4920.00";
        String note;

        PurchaseInvoiceInput build() {
            return new PurchaseInvoiceInput(SUPPLIER, number, ksefNumber, issueDate, receivedDate, dueDate, net, vat,
                    gross, null, null, note);
        }
    }

    private static List<String> fields(In in) {
        return PurchaseInvoiceRules.check(in.build(), TODAY).stream().map(FieldViolation::field).toList();
    }

    private static PurchaseCorrectionInput correction(String net, String vat, String gross, String reason) {
        return new PurchaseCorrectionInput("KFV/1/2026", TODAY, net, vat, gross, reason);
    }

    @Test
    void validInputPasses() {
        assertThat(fields(new In())).isEmpty();
        In full = new In();
        full.receivedDate = TODAY.minusDays(1);
        full.dueDate = TODAY.plusDays(14);
        full.ksefNumber = "5833012343-20261204-AB12CD34EF56-7A";
        full.note = "x".repeat(500);
        full.number = "n".repeat(64);
        assertThat(fields(full)).isEmpty();
    }

    @Test
    void sumMustMatch() {
        In in = new In();
        in.gross = "4920.01";
        assertThat(fields(in)).containsExactly("gross");
        PurchaseCorrectionInput c = correction("-800.00", "-120.00", "-919.00", "rabat");
        assertThat(PurchaseInvoiceRules.checkCorrection(c, TODAY)).extracting(FieldViolation::field)
                .containsExactly("gross");
        assertThat(PurchaseInvoiceRules.checkCorrection(correction("-800.00", "-184.00", "-984.00", "rabat"), TODAY))
                .isEmpty();
    }

    @Test
    void grossNegativeOnlyForCorrections() {
        In in = new In();
        in.net = "-4000.00";
        in.vat = "-920.00";
        in.gross = "-4920.00";
        assertThat(fields(in)).contains("gross");
        assertThat(PurchaseInvoiceRules.checkCorrection(correction("-4000.00", "-920.00", "-4920.00", "zwrot"), TODAY))
                .isEmpty();
        // a correction that changes nothing is refused
        assertThat(PurchaseInvoiceRules.checkCorrection(correction("0.00", "0.00", "0.00", "nic"), TODAY))
                .extracting(FieldViolation::field).containsExactly("gross");
        // an increasing correction is fine too
        assertThat(PurchaseInvoiceRules.checkCorrection(correction("100.00", "23.00", "123.00", "dopłata"), TODAY))
                .isEmpty();
    }

    @Test
    void correctionNeedsNumberReasonAndDate() {
        assertThat(PurchaseInvoiceRules.checkCorrection(new PurchaseCorrectionInput(" ", null, "-1.00", "0.00", "-1.00",
                " "), TODAY)).extracting(FieldViolation::field).containsExactlyInAnyOrder("number", "issueDate", "reason");
        assertThat(PurchaseInvoiceRules.checkCorrection(new PurchaseCorrectionInput("K", TODAY.plusDays(1), "-1.00",
                "0.00", "-1.00", "r".repeat(256)), TODAY)).extracting(FieldViolation::field)
                .containsExactlyInAnyOrder("issueDate", "reason");
    }

    @Test
    void defaultDueIsIssuePlusTermOr14() {
        LocalDate issue = LocalDate.of(2026, 12, 1);
        assertThat(PurchaseInvoiceRules.defaultDue(issue, null)).isEqualTo(LocalDate.of(2026, 12, 15));
        assertThat(PurchaseInvoiceRules.defaultDue(issue, 30)).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(PurchaseInvoiceRules.defaultDue(issue, 0)).isEqualTo(issue);
        assertThat(PurchaseInvoiceRules.defaultDue(issue, -5)).isEqualTo(LocalDate.of(2026, 12, 15));
    }

    @Test
    void dueOrReceivedBeforeIssueRefused() {
        In in = new In();
        in.dueDate = in.issueDate.minusDays(1);
        assertThat(fields(in)).containsExactly("dueDate");
        in = new In();
        in.receivedDate = in.issueDate.minusDays(1);
        assertThat(fields(in)).containsExactly("receivedDate");
        in = new In();
        in.receivedDate = TODAY.plusDays(1);
        assertThat(fields(in)).containsExactly("receivedDate");
        in = new In();
        in.dueDate = in.issueDate;
        in.receivedDate = in.issueDate;
        assertThat(fields(in)).isEmpty();
    }

    @Test
    void issueBefore2000OrFutureRefused() {
        In in = new In();
        in.issueDate = LocalDate.of(1, 1, 1);
        assertThat(fields(in)).containsExactly("issueDate");
        in.issueDate = LocalDate.of(1999, 12, 31);
        assertThat(fields(in)).containsExactly("issueDate");
        in.issueDate = LocalDate.of(2000, 1, 1);
        assertThat(fields(in)).isEmpty();
        in.issueDate = TODAY.plusDays(1);
        assertThat(fields(in)).containsExactly("issueDate");
        in.issueDate = null;
        assertThat(fields(in)).containsExactly("issueDate");
        in = new In();
        in.dueDate = LocalDate.of(+999999999, 1, 1);
        assertThat(fields(in)).containsExactly("dueDate");
    }

    @Test
    void textFieldsAreBounded() {
        In in = new In();
        in.number = " ";
        in.ksefNumber = "k".repeat(65);
        in.note = "n".repeat(501);
        assertThat(fields(in)).containsExactlyInAnyOrder("number", "ksefNumber", "note");
        in = new In();
        in.number = "n".repeat(65);
        assertThat(fields(in)).containsExactly("number");
        assertThat(PurchaseInvoiceRules.check(null, TODAY)).hasSize(1);
        assertThat(PurchaseInvoiceRules.check(new PurchaseInvoiceInput(null, "A", null, TODAY, null, null, "1.00", "0.00",
                "1.00", null, null, null), TODAY)).extracting(FieldViolation::field).containsExactly("counterpartyId");
    }

    @Test
    void amountFormatIsA400BeforeAnythingElse() {
        for (String bad : new String[] {"1e5", "1E+9", "0E-999999999", " 1 000", "0.001", "12345678901234", "", null, "abc"}) {
            In in = new In();
            in.gross = bad;
            assertThatThrownBy(() -> PurchaseInvoiceRules.check(in.build(), TODAY)).as("gross " + bad)
                    .isInstanceOf(BadRequestException.class);
        }
        assertThatThrownBy(() -> PurchaseInvoiceRules.checkCorrection(correction("1e5", "0.00", "0.00", "r"), TODAY))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void negativeNetOrVatOfAnInvoiceRefused() {
        In in = new In();
        in.net = "5000.00";
        in.vat = "-80.00";
        in.gross = "4920.00";
        assertThat(fields(in)).containsExactly("vat");
    }
}
