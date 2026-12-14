package com.marianciuc.nexifly.billing.direct;

import static org.assertj.core.api.Assertions.assertThat;

import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceStatus;
import com.marianciuc.nexifly.billing.invoice.KsefStatus;
import com.marianciuc.nexifly.billing.ksef.KsefSubmissions;
import org.junit.jupiter.api.Test;

/** {@code actions.canRetryKsef} is the predicate the retry endpoint enforces. */
class RetryRuleTest {

    private static Invoice invoice(InvoiceKind kind, InvoiceStatus status, KsefStatus ksef, String errorCode) {
        Invoice inv = new Invoice();
        inv.setKind(kind);
        inv.setStatus(status);
        inv.setKsefStatus(ksef);
        inv.setKsefErrorCode(errorCode);
        return inv;
    }

    @Test
    void viewAndEndpointAgreeForEveryKsefStatusAndRejectionCode() {
        for (KsefStatus ksef : KsefStatus.values()) {
            for (InvoiceStatus status : InvoiceStatus.values()) {
                for (String code : new String[] {null, "KSEF_410", KsefSubmissions.DUPLICATE_UNRESOLVED, "KSEF_UNREACHABLE"}) {
                    Invoice inv = invoice(InvoiceKind.DIRECT, status, ksef, code);
                    assertThat(DirectInvoiceViews.canRetryKsef(inv)).isEqualTo(KsefSubmissions.retryable(inv));
                }
            }
        }
    }

    @Test
    void onlyARejectedInvoiceThatIsNotCancelledCanBeRetriedWhateverTheRejectionCode() {
        assertThat(KsefSubmissions.retryable(invoice(InvoiceKind.DIRECT, InvoiceStatus.ISSUED, KsefStatus.REJECTED,
                KsefSubmissions.DUPLICATE_UNRESOLVED))).isTrue();
        assertThat(KsefSubmissions.retryable(invoice(InvoiceKind.ADVANCE, InvoiceStatus.ISSUED, KsefStatus.REJECTED,
                "KSEF_UNREACHABLE"))).isTrue();
        assertThat(KsefSubmissions.retryable(invoice(InvoiceKind.DIRECT, InvoiceStatus.CANCELLED, KsefStatus.REJECTED,
                null))).isFalse();
        assertThat(KsefSubmissions.retryable(invoice(InvoiceKind.DIRECT, InvoiceStatus.ISSUED, KsefStatus.ACCEPTED,
                null))).isFalse();
        assertThat(KsefSubmissions.retryable(invoice(InvoiceKind.PROFORMA, InvoiceStatus.ISSUED,
                KsefStatus.NOT_APPLICABLE, null))).isFalse();
    }
}
