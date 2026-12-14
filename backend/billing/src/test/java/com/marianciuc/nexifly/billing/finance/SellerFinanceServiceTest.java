package com.marianciuc.nexifly.billing.finance;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.invoice.InvoiceStatus;
import com.marianciuc.nexifly.billing.payment.Payment;
import com.marianciuc.nexifly.billing.payment.PaymentRepository;
import com.marianciuc.nexifly.billing.web.dto.FinanceDtos;
import com.marianciuc.nexifly.billing.web.dto.PaymentDtos;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** SCR-226: seller invoices, received payments, receivables, inflow delta, commission and the Friday payout projection. */
class SellerFinanceServiceTest {

    private final InvoiceRepository invoices = mock(InvoiceRepository.class);
    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final SellerFinanceService service = new SellerFinanceService(invoices, payments, CLOCK);
    private final UUID seller = UUID.randomUUID();

    @AfterEach
    void tearDown() {
        logout();
    }

    @Test
    void financeAggregatesInvoicesPaymentsAndWeeklyPayouts() {
        login(user(seller, "SALES_MANAGER"));
        // goods1: paid 615 via P24 on Tue 10.03 + 100 by card today (bookedAt unset → createdAt)
        Invoice goods1 = goods(InvoiceStatus.PARTIALLY_PAID, "1000", "1230", "715", "2026-03-02T09:00:00Z", "30");
        goods1.setCommissionRate(new BigDecimal("3.00"));
        Invoice goods2 = goods(InvoiceStatus.PAID, "2000", "2460", "2460", "2026-02-20T09:00:00Z", "60");
        Invoice goods3 = goods(InvoiceStatus.OVERDUE, "100", "123", "0", "2026-01-10T09:00:00Z", "3");
        Invoice correction1 = invoice(InvoiceKind.CORRECTION, InvoiceStatus.ISSUED, "-100", "-123", "0", Instant.parse("2026-03-15T09:00:00Z"));
        correction1.setCorrectsInvoiceId(goods1.getId());
        Invoice correction2 = invoice(InvoiceKind.CORRECTION, InvoiceStatus.ISSUED, "-10", "-12.30", "0", Instant.parse("2026-02-21T09:00:00Z"));
        correction2.setCorrectsInvoiceId(goods2.getId()); // original without a commission rate → no commission share
        Invoice cancelled = goods(InvoiceStatus.CANCELLED, "500", "615", "0", "2026-03-01T09:00:00Z", "15");
        when(invoices.findForIssuer(eq(seller), anyCollection()))
                .thenReturn(List.of(goods1, goods2, goods3, correction1, correction2, cancelled));

        Payment p24 = payment(goods1.getId(), Payment.Method.STRIPE, Payment.Status.SUCCEEDED, "615", Instant.parse("2026-03-10T10:00:00Z"));
        p24.setChannel("p24");
        Payment card = payment(goods1.getId(), Payment.Method.STRIPE, Payment.Status.SUCCEEDED, "100", null);
        card.setCreatedAt(Instant.parse("2026-03-18T08:00:00Z"));
        Payment transfer = payment(goods2.getId(), Payment.Method.BANK_TRANSFER, Payment.Status.PARTIALLY_REFUNDED, "2460", Instant.parse("2026-02-25T10:00:00Z"));
        transfer.setBankReference("REF-1");
        transfer.setRefundedAmount(money("100"));
        Payment failed = payment(goods3.getId(), Payment.Method.STRIPE, Payment.Status.FAILED, "123", Instant.parse("2026-03-11T10:00:00Z"));
        when(payments.findByInvoiceIdIn(any())).thenReturn(List.of(p24, card, transfer, failed));

        FinanceDtos.SellerFinance f = service.finance();

        assertThat(f.invoices()).extracting(FinanceDtos.SellerInvoice::number).containsExactly(
                correction1.getNumber(), goods1.getNumber(), correction2.getNumber(), goods2.getNumber(), goods3.getNumber());
        FinanceDtos.SellerInvoice c1 = f.invoices().get(0);
        assertThat(c1.kind()).isEqualTo("CORRECTION");
        assertThat(c1.method()).isEqualTo("CORRECTION");
        assertThat(c1.commission()).isEqualTo("3.00"); // −100 × 3 % given back to the seller
        FinanceDtos.SellerInvoice g1 = f.invoices().get(1);
        assertThat(g1.status()).isEqualTo("PARTIALLY_PAID");
        assertThat(g1.method()).isEqualTo("STRIPE");
        assertThat(g1.commission()).isEqualTo("-30.00");
        assertThat(g1.balance()).isEqualTo("515.00");
        assertThat(f.invoices().get(2).commission()).isNull();
        assertThat(f.invoices().get(3)).extracting(FinanceDtos.SellerInvoice::status, FinanceDtos.SellerInvoice::method)
                .containsExactly("PAID", "TRANSFER");
        FinanceDtos.SellerInvoice g3 = f.invoices().get(4);
        assertThat(g3.status()).isEqualTo("ISSUED"); // overdue without money is shown as issued
        assertThat(g3.commission()).isNull();        // commission is shown once money arrived

        assertThat(f.payments()).extracting(PaymentDtos.SellerPayment::id)
                .containsExactly(card.getId().toString(), p24.getId().toString(), transfer.getId().toString());
        assertThat(f.payments()).extracting(PaymentDtos.SellerPayment::reference)
                .containsExactly("Stripe · karta", "Stripe · Przelewy24", "REF-1");
        assertThat(f.payments()).extracting(PaymentDtos.SellerPayment::method).containsExactly("STRIPE", "STRIPE", "TRANSFER");

        assertThat(f.receivables()).isEqualTo("638.00"); // 515 + 123
        assertThat(f.receivablesCount()).isEqualTo(2);
        assertThat(f.inflowMonth()).isEqualTo("715.00");
        assertThat(f.inflowDeltaPct()).isEqualTo(-70.9); // 715 vs 2460
        assertThat(f.commissionMonth()).isEqualTo("-27.00"); // −30 + 3

        assertThat(f.payouts()).containsExactly(
                new FinanceDtos.SellerPayout("po-2026-03-20", "2026-03-20T11:00:00Z", "97.56", "PLANNED", 1),
                new FinanceDtos.SellerPayout("po-2026-03-13", "2026-03-13T11:00:00Z", "600.00", "PAID", 1),
                new FinanceDtos.SellerPayout("po-2026-02-27", "2026-02-27T11:00:00Z", "2300.00", "PAID", 1));
        assertThat(f.nextPayout()).isEqualTo(f.payouts().getFirst());
    }

    @Test
    void emptySellerHasZeroesAndNoNextPayout() {
        login(user(seller, "COMPANY_ADMIN"));
        when(invoices.findForIssuer(eq(seller), anyCollection())).thenReturn(List.of());
        when(payments.findByInvoiceIdIn(any())).thenReturn(List.of());

        FinanceDtos.SellerFinance f = service.finance();

        assertThat(f.invoices()).isEmpty();
        assertThat(f.receivables()).isEqualTo("0.00");
        assertThat(f.inflowDeltaPct()).isEqualTo(0);
        assertThat(f.nextPayout()).isNull();
    }

    @Test
    void financeRequiresACompany() {
        assertThatThrownBy(service::finance)
                .isInstanceOfSatisfying(DomainException.class, e -> assertThat(e.getCode()).isEqualTo(ErrorCodes.AUTH_REQUIRED));
    }

    @Test
    void sellerPaymentWithoutInvoiceOrReferenceHasBlankFields() {
        Payment p = payment(UUID.randomUUID(), Payment.Method.BANK_TRANSFER, Payment.Status.SUCCEEDED, "10", Instant.parse("2026-03-01T10:00:00Z"));

        PaymentDtos.SellerPayment row = SellerFinanceService.sellerPaymentOf(p, null);

        assertThat(row.invoiceNumber()).isEmpty();
        assertThat(row.buyer()).isEmpty();
        assertThat(row.reference()).isEmpty();
        assertThat(row.method()).isEqualTo("TRANSFER");
        assertThat(row.amount()).isEqualTo("10.00");
    }

    @Test
    void overdueWithMoneyAndCorrectedInvoicesMapToFrontendStatuses() {
        Invoice partial = goods(InvoiceStatus.OVERDUE, "100", "123", "23", "2026-03-01T09:00:00Z", "3");
        Invoice corrected = goods(InvoiceStatus.CORRECTED, "100", "123", "0", "2026-03-01T09:00:00Z", "3");

        assertThat(SellerFinanceService.sellerInvoice(partial, List.of(), java.util.Map.of()).status()).isEqualTo("PARTIALLY_PAID");
        assertThat(SellerFinanceService.sellerInvoice(corrected, List.of(), java.util.Map.of()).status()).isEqualTo("CORRECTED");
        assertThat(SellerFinanceService.deltaPct(money("150"), money("100"))).isEqualTo(50L);
    }

    private Invoice goods(InvoiceStatus status, String net, String gross, String paid, String issuedAt, String commission) {
        Invoice i = invoice(InvoiceKind.GOODS, status, net, gross, paid, Instant.parse(issuedAt));
        i.setIssuerCompanyId(seller);
        i.setOrderId(UUID.randomUUID());
        i.setOrderNumber("ZAM-" + i.getId().toString().substring(0, 4));
        i.setBuyerName("Pomorze Bud");
        i.setCommissionNet(money(commission));
        return i;
    }
}
