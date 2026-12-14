package com.marianciuc.nexifly.billing.connect;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.invoice.InvoiceStatus;
import com.marianciuc.nexifly.billing.payment.Payment;
import com.marianciuc.nexifly.billing.payment.PaymentRepository;
import com.marianciuc.nexifly.billing.web.dto.FinanceDtos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static com.marianciuc.nexifly.billing.BillingFixtures.CLOCK;
import static com.marianciuc.nexifly.billing.BillingFixtures.invoice;
import static com.marianciuc.nexifly.billing.BillingFixtures.login;
import static com.marianciuc.nexifly.billing.BillingFixtures.logout;
import static com.marianciuc.nexifly.billing.BillingFixtures.money;
import static com.marianciuc.nexifly.billing.BillingFixtures.payment;
import static com.marianciuc.nexifly.billing.BillingFixtures.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** WS-8: real payouts replace the forecast; the forecast stays only for provider payments without a transfer row. */
class ConnectAwareSellerFinanceTest {

    private final InvoiceRepository invoices = mock(InvoiceRepository.class);
    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final SellerPayoutSource source = mock(SellerPayoutSource.class);
    private final ConnectAwareSellerFinance service = new ConnectAwareSellerFinance(invoices, payments, CLOCK, List.of(source));
    private final UUID seller = UUID.randomUUID();

    @AfterEach
    void tearDown() {
        logout();
    }

    @Test
    void realRowsAreShownAndOnlyUncoveredProviderPaymentsKeepTheForecast() {
        login(user(seller, "SALES_MANAGER"));
        Invoice goods = invoice(InvoiceKind.GOODS, InvoiceStatus.PAID, "1000", "1230", "1230", Instant.parse("2026-03-02T09:00:00Z"));
        when(invoices.findForIssuer(eq(seller), anyCollection())).thenReturn(List.of(goods));
        Payment covered = payment(goods.getId(), Payment.Method.STRIPE, Payment.Status.SUCCEEDED, "615", Instant.parse("2026-03-10T10:00:00Z"));
        Payment uncovered = payment(goods.getId(), Payment.Method.STRIPE, Payment.Status.SUCCEEDED, "100", Instant.parse("2026-03-17T10:00:00Z"));
        Payment bank = payment(goods.getId(), Payment.Method.BANK_TRANSFER, Payment.Status.SUCCEEDED, "515", Instant.parse("2026-03-11T10:00:00Z"));
        when(payments.findByInvoiceIdIn(any())).thenReturn(List.of(covered, uncovered, bank));
        when(source.coveredPayments(seller)).thenReturn(Set.of(covered.getId()));
        when(source.payoutsOf(seller)).thenReturn(List.of(
                new SellerPayoutSource.PayoutRow("t1", Instant.parse("2026-03-12T10:00:00Z"), money("590"), "PAID", "STRIPE_TRANSFER", "ZAM-1", "tr_1"),
                new SellerPayoutSource.PayoutRow("po_1", Instant.parse("2026-03-14T10:00:00Z"), money("590"), "PAID", "STRIPE_PAYOUT", null, "po_1")));

        FinanceDtos.SellerFinance f = service.finance();

        assertThat(f.payouts()).extracting(FinanceDtos.SellerPayout::source).containsExactly("FORECAST", "STRIPE_PAYOUT", "STRIPE_TRANSFER");
        FinanceDtos.SellerPayout transfer = f.payouts().get(2);
        assertThat(transfer).extracting(FinanceDtos.SellerPayout::amount, FinanceDtos.SellerPayout::orderNumber,
                FinanceDtos.SellerPayout::reference, FinanceDtos.SellerPayout::invoices).containsExactly("590.00", "ZAM-1", "tr_1", 1);
        assertThat(f.payouts().get(1).invoices()).isZero();
        // forecast = the uncovered 100.00 card payment only (no commission rate on the invoice): the bank payment is no payout
        assertThat(f.payouts().get(0).amount()).isEqualTo("100.00");
    }
}
