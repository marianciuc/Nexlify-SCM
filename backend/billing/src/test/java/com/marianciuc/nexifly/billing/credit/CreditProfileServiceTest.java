package com.marianciuc.nexifly.billing.credit;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.billing.company.CompanyDirectory;
import com.marianciuc.nexifly.billing.company.CompanyProfile;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.invoice.InvoiceStatus;
import com.marianciuc.nexifly.billing.payment.Payment;
import com.marianciuc.nexifly.billing.payment.PaymentRepository;
import com.marianciuc.nexifly.billing.web.dto.InvoiceDtos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static com.marianciuc.nexifly.billing.BillingFixtures.CLOCK;
import static com.marianciuc.nexifly.billing.BillingFixtures.invoice;
import static com.marianciuc.nexifly.billing.BillingFixtures.login;
import static com.marianciuc.nexifly.billing.BillingFixtures.logout;
import static com.marianciuc.nexifly.billing.BillingFixtures.payment;
import static com.marianciuc.nexifly.billing.BillingFixtures.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** SCR-125: the scorer input (vault 36 §2) is derived from the buyer's own 90-day invoice and payment history. */
class CreditProfileServiceTest {

    private final CompanyDirectory companies = mock(CompanyDirectory.class);
    private final InvoiceRepository invoices = mock(InvoiceRepository.class);
    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final CreditProfileService service = new CreditProfileService(companies, invoices, payments, CLOCK);
    private final UUID buyer = UUID.randomUUID();

    @AfterEach
    void tearDown() {
        logout();
    }

    @Test
    void inputCountsOrdersTimeoutsLatePaymentsExposureAndAverageMonthlyPaid() {
        UUID orderA = UUID.randomUUID();
        Invoice goodsLate = inv(InvoiceKind.GOODS, InvoiceStatus.PAID, "1230", "1230", "2026-02-01T09:00:00Z", orderA);
        goodsLate.setDueAt(Instant.parse("2026-02-03T09:00:00Z"));
        Invoice transportLate = inv(InvoiceKind.TRANSPORT, InvoiceStatus.PAID, "123", "123", "2026-02-01T09:00:00Z", orderA);
        transportLate.setDueAt(Instant.parse("2026-02-03T09:00:00Z"));
        Invoice timeout = inv(InvoiceKind.GOODS, InvoiceStatus.CANCELLED, "999", "0", "2026-03-01T09:00:00Z", UUID.randomUUID());
        timeout.setReason("Payment timeout (48h)");
        Invoice overdue = inv(InvoiceKind.GOODS, InvoiceStatus.OVERDUE, "500", "0", "2026-03-05T09:00:00Z", UUID.randomUUID());
        Invoice open = inv(InvoiceKind.GOODS, InvoiceStatus.PARTIALLY_PAID, "1000", "200", "2026-03-10T09:00:00Z", UUID.randomUUID());
        Invoice onTime = inv(InvoiceKind.GOODS, InvoiceStatus.PAID, "600", "600", "2026-01-15T09:00:00Z", UUID.randomUUID());
        onTime.setDueAt(Instant.parse("2026-01-20T09:00:00Z"));
        Invoice outsideWindow = inv(InvoiceKind.GOODS, InvoiceStatus.PAID, "3000", "3000", "2025-11-01T09:00:00Z", UUID.randomUUID());
        outsideWindow.setDueAt(Instant.parse("2025-11-02T09:00:00Z"));
        when(invoices.findForBuyer(eq(buyer), any()))
                .thenReturn(List.of(goodsLate, transportLate, timeout, overdue, open, onTime, outsideWindow));
        when(payments.findByInvoiceIdIn(any())).thenReturn(List.of(
                payment(goodsLate.getId(), Payment.Method.STRIPE, Payment.Status.SUCCEEDED, "600", Instant.parse("2026-02-02T09:00:00Z")),
                payment(goodsLate.getId(), Payment.Method.BANK_TRANSFER, Payment.Status.SUCCEEDED, "630", Instant.parse("2026-02-05T09:00:00Z")),
                payment(transportLate.getId(), Payment.Method.BANK_TRANSFER, Payment.Status.SUCCEEDED, "123", Instant.parse("2026-02-04T09:00:00Z")),
                payment(onTime.getId(), Payment.Method.STRIPE, Payment.Status.SUCCEEDED, "600", Instant.parse("2026-01-18T09:00:00Z")),
                payment(outsideWindow.getId(), Payment.Method.STRIPE, Payment.Status.SUCCEEDED, "3000", Instant.parse("2025-11-20T09:00:00Z")),
                payment(overdue.getId(), Payment.Method.STRIPE, Payment.Status.FAILED, "500", Instant.parse("2026-03-06T09:00:00Z"))));
        CompanyProfile profile = new CompanyProfile(buyer, "Pomorze Bud", "5840000000", "", "");
        profile.setKybRisk("LOW");
        profile.setVerifiedAt(Instant.parse("2025-12-08T10:00:00Z"));

        BuyerCreditScorer.Input in = service.input(buyer, profile);

        assertThat(in.kybRisk()).isEqualTo("LOW");
        assertThat(in.ageDays()).isEqualTo(100);
        assertThat(in.orders()).isEqualTo(5);          // GOODS orders in 90 days (the old one excluded)
        assertThat(in.timeoutCancels()).isEqualTo(1);
        assertThat(in.overdueInvoices()).isEqualTo(2); // order A (paid late, GOODS + TRANSPORT once) + the overdue one
        assertThat(in.openUnpaidGross()).isEqualByComparingTo("1300.00");
        assertThat(in.avgMonthlyPaid()).isEqualByComparingTo("717.67"); // (1230 + 123 + 200 + 600) / 3
    }

    @Test
    void mineReportsKybAndTierFromTheProfile() {
        login(user(buyer, "PURCHASER"));
        CompanyProfile profile = new CompanyProfile(buyer, "Pomorze Bud", "5840000000", "", "");
        profile.setKybRisk("HIGH");
        profile.setKybVerified(true);
        profile.setVerifiedAt(Instant.parse("2026-03-10T10:00:00Z"));
        when(companies.find(buyer)).thenReturn(Optional.of(profile));
        when(invoices.findForBuyer(eq(buyer), any())).thenReturn(List.of(
                inv(InvoiceKind.GOODS, InvoiceStatus.OVERDUE, "20000", "0", "2026-03-11T09:00:00Z", UUID.randomUUID())));
        when(payments.findByInvoiceIdIn(any())).thenReturn(List.of());

        InvoiceDtos.BuyerCreditProfile p = service.mine();

        // 30·1 + 25·(1 − 8/180) + 25·min(1, 2/2) + 20·1 = 98.9 → D
        assertThat(p).isEqualTo(new InvoiceDtos.BuyerCreditProfile("HIGH", true, "D", 24));
    }

    @Test
    void unknownCompanyWithoutHistoryIsMediumAndNewSoTierB() {
        login(user(buyer, "PURCHASER"));
        when(companies.find(buyer)).thenReturn(Optional.empty());
        when(invoices.findForBuyer(eq(buyer), any())).thenReturn(List.of());
        when(payments.findByInvoiceIdIn(any())).thenReturn(List.of());

        InvoiceDtos.BuyerCreditProfile p = service.mine();

        assertThat(p).isEqualTo(new InvoiceDtos.BuyerCreditProfile("MEDIUM", false, "B", 48));
    }

    @Test
    void ageFallsBackToTheFirstInvoiceWhenTheProfileHasNoVerificationDate() {
        CompanyProfile profile = new CompanyProfile(buyer, "Pomorze Bud", "5840000000", "", "");
        when(invoices.findForBuyer(eq(buyer), any())).thenReturn(List.of(
                inv(InvoiceKind.GOODS, InvoiceStatus.PAID, "100", "100", "2026-02-16T10:00:00Z", UUID.randomUUID()),
                inv(InvoiceKind.GOODS, InvoiceStatus.PAID, "100", "100", "2026-03-01T10:00:00Z", UUID.randomUUID())));
        when(payments.findByInvoiceIdIn(any())).thenReturn(List.of());

        assertThat(service.input(buyer, profile).ageDays()).isEqualTo(30);
        assertThat(service.input(buyer, profile).kybRisk()).isEqualTo("MEDIUM");
    }

    private Invoice inv(InvoiceKind kind, InvoiceStatus status, String gross, String paid, String issuedAt, UUID orderId) {
        Invoice i = invoice(kind, status, gross, gross, paid, Instant.parse(issuedAt));
        i.setBuyerCompanyId(buyer);
        i.setOrderId(orderId);
        return i;
    }
}
