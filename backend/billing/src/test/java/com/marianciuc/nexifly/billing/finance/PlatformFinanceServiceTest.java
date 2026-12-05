package com.marianciuc.nexifly.billing.finance;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.billing.commission.CommissionAccrual;
import com.marianciuc.nexifly.billing.commission.CommissionAccrualRepository;
import com.marianciuc.nexifly.billing.commission.CommissionService;
import com.marianciuc.nexifly.billing.common.BillingErrors;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.invoice.InvoiceStatus;
import com.marianciuc.nexifly.billing.payment.PaymentService;
import com.marianciuc.nexifly.billing.payment.Refund;
import com.marianciuc.nexifly.billing.payment.RefundRepository;
import com.marianciuc.nexifly.billing.payment.RefundService;
import com.marianciuc.nexifly.billing.web.dto.FinanceDtos;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static com.marianciuc.nexifly.billing.BillingFixtures.CLOCK;
import static com.marianciuc.nexifly.billing.BillingFixtures.NOW;
import static com.marianciuc.nexifly.billing.BillingFixtures.invoice;
import static com.marianciuc.nexifly.billing.BillingFixtures.login;
import static com.marianciuc.nexifly.billing.BillingFixtures.logout;
import static com.marianciuc.nexifly.billing.BillingFixtures.money;
import static com.marianciuc.nexifly.billing.BillingFixtures.props;
import static com.marianciuc.nexifly.billing.BillingFixtures.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** SCR-601…608: KPI arithmetic, accrual statuses, rate input, bank-transfer reconciliation and manual refunds. */
class PlatformFinanceServiceTest {

    private final InvoiceRepository invoices = mock(InvoiceRepository.class);
    private final CommissionAccrualRepository accruals = mock(CommissionAccrualRepository.class);
    private final CommissionService commissions = mock(CommissionService.class);
    private final BankTransferRepository transfers = mock(BankTransferRepository.class);
    private final RefundRepository refunds = mock(RefundRepository.class);
    private final RefundService refundService = mock(RefundService.class);
    private final PaymentService paymentService = mock(PaymentService.class);
    private final PlatformFinanceService service = new PlatformFinanceService(invoices, accruals, commissions, transfers,
            refunds, refundService, paymentService, props(), CLOCK);

    private CurrentUser officer;

    @BeforeEach
    void setUp() {
        officer = login(user(UUID.randomUUID(), "FINANCE_OFFICER"));
    }

    @AfterEach
    void tearDown() {
        logout();
    }

    // ----------------------------------------------------------------------------------------- summary

    @Test
    void summaryComputesGmvRevenueTakeRateAndShortcutsForThePeriod() {
        UUID seller = UUID.randomUUID();
        Invoice goodsMar = invoice(InvoiceKind.GOODS, InvoiceStatus.ISSUED, "10000", "12300", "0", Instant.parse("2026-03-05T09:00:00Z"));
        Invoice goodsFeb = invoice(InvoiceKind.GOODS, InvoiceStatus.PAID, "8000", "9840", "9840", Instant.parse("2026-02-10T09:00:00Z"));
        Invoice transportMar = invoice(InvoiceKind.TRANSPORT, InvoiceStatus.ISSUED, "500", "615", "0", Instant.parse("2026-03-04T09:00:00Z"));
        Invoice transportFeb = invoice(InvoiceKind.TRANSPORT, InvoiceStatus.PAID, "400", "492", "492", Instant.parse("2026-02-11T09:00:00Z"));
        Invoice cancelled = invoice(InvoiceKind.GOODS, InvoiceStatus.CANCELLED, "99999", "99999", "0", Instant.parse("2026-03-01T09:00:00Z"));
        Invoice bankTransferGoods = invoice(InvoiceKind.GOODS, InvoiceStatus.ISSUED, "77777", "77777", "0", Instant.parse("2026-03-02T09:00:00Z"));
        bankTransferGoods.setTransferId(UUID.randomUUID());
        when(invoices.findIssuedBetween(Instant.parse("2025-09-30T22:00:00Z"), Instant.parse("2026-03-31T22:00:00Z")))
                .thenReturn(List.of(goodsMar, goodsFeb, transportMar, transportFeb, cancelled, bankTransferGoods));
        when(accruals.findAllByOrderByAccruedAtDesc()).thenReturn(List.of(
                accrual(seller, "2026-03", "300.00", null, CommissionAccrual.ACCRUAL),
                accrual(seller, "2026-02", "240.00", UUID.randomUUID(), CommissionAccrual.ACCRUAL)));
        when(commissions.rates()).thenReturn(List.of(
                new CommissionService.RateView("steel", "Stal", new BigDecimal("3.00"), "2026-01-01", "ACTIVE", null, 4),
                new CommissionService.RateView("wood", "Drewno", new BigDecimal("2.50"), "2026-04-01", "SCHEDULED", new BigDecimal("3.00"), 2)));
        when(commissions.history()).thenReturn(List.of(
                new CommissionService.RateChangeView("1", "Drewno", new BigDecimal("3"), new BigDecimal("2.5"), "2026-04-01", "ops", true),
                new CommissionService.RateChangeView("2", "Stal", new BigDecimal("4"), new BigDecimal("3"), "2026-02-01", "ops", false)));
        when(transfers.findAll()).thenReturn(List.of(transfer("ASSIGNED", "100"), transfer("TO_ASSIGN", "50"), transfer("NO_MATCH", "70")));
        when(refunds.countByModeAndStatus("MANUAL", Refund.TO_DO)).thenReturn(3L);
        when(invoices.countByKindAndPeriod(InvoiceKind.COMMISSION, "2026-03")).thenReturn(1L);

        FinanceDtos.PlatformFinanceSummary s = service.summary(" 2026-03 ");

        assertThat(s.period()).isEqualTo("2026-03");
        assertThat(s.asOf()).isEqualTo("2026-03-05"); // newest issue date in the period
        assertThat(s.gmv()).isEqualTo("10000.00");    // cancelled and bank-transfer invoices excluded
        assertThat(s.gmvDeltaPct()).isEqualTo(25L);   // 10000 vs 8000
        assertThat(s.revenue()).isEqualTo("800.00");  // commission 300 + transport 500
        assertThat(s.revenueDeltaPct()).isEqualTo(25L); // 800 vs 640
        assertThat(s.takeRate()).isEqualTo(8L);
        assertThat(s.takeRateDeltaPp()).isEqualTo(0L);
        assertThat(s.takeRateTarget()).containsExactly(4.5, 5L);
        assertThat(s.commissionInvoices()).isEqualTo(1);
        assertThat(s.commissionInvoicesToIssue()).isEqualTo(1);
        assertThat(s.months()).extracting(FinanceDtos.PlatformFinanceMonth::month)
                .containsExactly("2025-10", "2025-11", "2025-12", "2026-01", "2026-02", "2026-03");
        assertThat(s.months().get(5)).isEqualTo(new FinanceDtos.PlatformFinanceMonth("2026-03", 300L, 500L, 0));
        assertThat(s.months().get(4)).isEqualTo(new FinanceDtos.PlatformFinanceMonth("2026-02", 240L, 400L, 0));
        assertThat(s.months().get(0)).isEqualTo(new FinanceDtos.PlatformFinanceMonth("2025-10", 0L, 0L, 0));
        assertThat(s.shortcuts()).isEqualTo(new FinanceDtos.Shortcuts(1, 1, 2, "2026-02-01", 2, 3));
    }

    @Test
    void summaryOfTheCurrentEmptyMonthIsZeroAndAsOfToday() {
        when(invoices.findIssuedBetween(any(), any())).thenReturn(List.of());
        when(accruals.findAllByOrderByAccruedAtDesc()).thenReturn(List.of());
        when(commissions.rates()).thenReturn(List.of());
        when(commissions.history()).thenReturn(List.of());
        when(transfers.findAll()).thenReturn(List.of());

        FinanceDtos.PlatformFinanceSummary s = service.summary(null);

        assertThat(s.period()).isEqualTo("2026-03");
        assertThat(s.asOf()).isEqualTo("2026-03-18");
        assertThat(s.gmv()).isEqualTo("0.00");
        assertThat(s.gmvDeltaPct()).isEqualTo(0);
        assertThat(s.takeRate()).isEqualTo(0L);
        assertThat(s.shortcuts().lastRateChange()).isEmpty();
    }

    @Test
    void summaryOfAPastEmptyMonthIsAsOfItsLastDay() {
        when(invoices.findIssuedBetween(any(), any())).thenReturn(List.of());
        when(accruals.findAllByOrderByAccruedAtDesc()).thenReturn(List.of());
        when(commissions.rates()).thenReturn(List.of());
        when(commissions.history()).thenReturn(List.of());
        when(transfers.findAll()).thenReturn(List.of());

        assertThat(service.summary("2026-02").asOf()).isEqualTo("2026-02-28");
    }

    @Test
    void summaryRejectsAMalformedPeriod() {
        assertThatThrownBy(() -> service.summary("March"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("YYYY-MM");
    }

    // ----------------------------------------------------------------------------------------- accruals

    @Test
    void accrualsCarryInvoiceNumberAndDerivedStatus() {
        UUID seller = UUID.randomUUID();
        Invoice commissionInvoice = invoice(InvoiceKind.COMMISSION, InvoiceStatus.ISSUED, "300", "369", "0", NOW);
        CommissionAccrual invoiced = accrual(seller, "2026-02", "300.00", commissionInvoice.getId(), CommissionAccrual.ACCRUAL);
        CommissionAccrual open = accrual(seller, "2026-03", "45.50", null, CommissionAccrual.ACCRUAL);
        CommissionAccrual correction = accrual(seller, "2026-03", "-12.00", null, CommissionAccrual.CORRECTION);
        when(accruals.findAllByOrderByAccruedAtDesc()).thenReturn(List.of(invoiced, open, correction));
        when(invoices.findAllById(List.of(commissionInvoice.getId()))).thenReturn(List.of(commissionInvoice));

        List<FinanceDtos.CommissionAccrual> rows = service.accruals();

        assertThat(rows).extracting(FinanceDtos.CommissionAccrual::status).containsExactly("INVOICED", "ACCRUED", "CORRECTION");
        assertThat(rows).extracting(FinanceDtos.CommissionAccrual::invoiceNumber)
                .containsExactly(commissionInvoice.getNumber(), null, null);
        assertThat(rows.get(1).commission()).isEqualTo("45.50");
        assertThat(rows.get(1).rate()).isEqualTo(3L);
        assertThat(rows.get(2).commission()).isEqualTo("-12.00");
    }

    // ----------------------------------------------------------------------------------------- rates

    @Test
    void ratesAndHistoryAreMappedToWireNumbers() {
        when(commissions.rates()).thenReturn(List.of(
                new CommissionService.RateView("steel", "Stal", new BigDecimal("3.00"), "2026-01-01", "ACTIVE", null, 4),
                new CommissionService.RateView("wood", "Drewno", new BigDecimal("2.50"), "2026-04-01", "SCHEDULED", new BigDecimal("3.00"), 2)));
        when(commissions.history()).thenReturn(List.of(
                new CommissionService.RateChangeView("1", "Drewno", new BigDecimal("3.00"), new BigDecimal("2.50"), "2026-04-01", "ops", true)));

        assertThat(service.rates()).containsExactly(
                new FinanceDtos.CommissionRate("steel", "Stal", 3L, "2026-01-01", "ACTIVE", null, 4),
                new FinanceDtos.CommissionRate("wood", "Drewno", 2.5, "2026-04-01", "SCHEDULED", 3L, 2));
        assertThat(service.rateHistory()).containsExactly(
                new FinanceDtos.CommissionRateChange("1", "Drewno", 3L, 2.5, "2026-04-01", "ops", true));
    }

    @Test
    void setRateAcceptsDateOrDateTimeAndRejectsGarbage() {
        when(commissions.setRate("steel", new BigDecimal("4.00"), LocalDate.of(2026, 4, 1), "ops@nexlify"))
                .thenReturn(new CommissionService.RateView("steel", "Stal", new BigDecimal("4.00"), "2026-04-01", "SCHEDULED", new BigDecimal("3.00"), 4));

        FinanceDtos.CommissionRate r = service.setRate(
                new FinanceDtos.SetCommissionRateInput("steel", new BigDecimal("4.00"), "2026-04-01T00:00:00.000Z"), "ops@nexlify");

        assertThat(r.status()).isEqualTo("SCHEDULED");
        assertThat(r.rate()).isEqualTo(4L);
        assertThat(r.previousRate()).isEqualTo(3L);
        assertThatThrownBy(() -> service.setRate(new FinanceDtos.SetCommissionRateInput("steel", BigDecimal.TEN, "01.04.2026"), "ops"))
                .isInstanceOf(BadRequestException.class);
    }

    // ----------------------------------------------------------------------------------------- transfers

    @Test
    void transfersAreListedNewestFirst() {
        BankTransfer t = transfer("TO_ASSIGN", "1234.5");
        when(transfers.findAllByOrderByBookedAtDescImportedAtDesc()).thenReturn(List.of(t));

        assertThat(service.transfers()).containsExactly(new FinanceDtos.BankTransfer(t.getId().toString(), "2026-03-16",
                "PL61109010140000071219812874", "Pomorze Bud", "1234.50", "FV/1/2026", null, "TO_ASSIGN"));
    }

    @Test
    void transferStatsCountTheLastSevenDays() {
        BankTransfer recent = transfer("ASSIGNED", "100");
        recent.setAssignedAt(NOW.minusSeconds(3600));
        recent.setOverpayment(money("20"));
        BankTransfer old = transfer("ASSIGNED", "400");
        old.setAssignedAt(NOW.minusSeconds(10 * 86400));
        old.setImportedAt(NOW.minusSeconds(11 * 86400));
        BankTransfer waitingNew = transfer("TO_ASSIGN", "70");
        waitingNew.setImportedAt(NOW.minusSeconds(60));
        BankTransfer waitingNew2 = transfer("NO_MATCH", "30");
        waitingNew2.setImportedAt(NOW.minusSeconds(120));
        when(transfers.findAll()).thenReturn(List.of(recent, old, waitingNew, waitingNew2));

        FinanceDtos.BankTransferStats s = service.transferStats();

        assertThat(s.lastImportAt()).isEqualTo(NOW.minusSeconds(60).toString());
        assertThat(s.assigned7d()).isEqualTo(1);
        assertThat(s.assigned7dAmount()).isEqualTo("100.00");
        assertThat(s.overpayments()).isEqualTo(1);
        assertThat(s.overpaymentsAmount()).isEqualTo("20.00");
        assertThat(s.unassignedDelta()).isEqualTo(1); // 2 new unassigned − 1 assigned
    }

    @Test
    void transferStatsWithoutImportsFallBackToNow() {
        when(transfers.findAll()).thenReturn(List.of());
        FinanceDtos.BankTransferStats s = service.transferStats();
        assertThat(s.lastImportAt()).isEqualTo(NOW.toString());
        assertThat(s.assigned7dAmount()).isEqualTo("0.00");
    }

    @Test
    void assignBooksUpToTheBalanceAndRecordsTheOverpayment() {
        BankTransfer t = transfer("TO_ASSIGN", "1500");
        when(transfers.findById(t.getId())).thenReturn(Optional.of(t));
        Invoice older = invoice(InvoiceKind.GOODS, InvoiceStatus.CANCELLED, "1000", "1230", "0", NOW.minusSeconds(90000));
        Invoice inv = invoice(InvoiceKind.GOODS, InvoiceStatus.ISSUED, "1000", "1230", "0", NOW.minusSeconds(3600));
        Invoice correction = invoice(InvoiceKind.CORRECTION, InvoiceStatus.ISSUED, "-10", "-12.3", "0", NOW);
        inv.setNumber("FV/7/2026");
        when(invoices.findByNumber("FV/7/2026")).thenReturn(List.of(older, inv, correction));

        FinanceDtos.BankTransfer out = service.assign(t.getId(), "  FV/7/2026 ");

        verify(paymentService).bookTransfer(inv, money("1230"), Instant.parse("2026-03-16T11:00:00Z"),
                "MT940/" + t.getId().toString().substring(0, 8), officer.userId());
        assertThat(out.status()).isEqualTo("ASSIGNED");
        assertThat(out.assignedInvoice()).isEqualTo("FV/7/2026");
        assertThat(t.getOverpayment()).isEqualByComparingTo("270.00");
        assertThat(t.getAssignedAt()).isEqualTo(NOW);
        assertThat(t.getAssignedBy()).isEqualTo(officer.userId());
    }

    @Test
    void assignRejectsAnAlreadyAssignedTransfer() {
        BankTransfer t = transfer("ASSIGNED", "10");
        t.setAssignedInvoice("FV/1/2026");
        when(transfers.findById(t.getId())).thenReturn(Optional.of(t));

        assertThatThrownBy(() -> service.assign(t.getId(), "FV/2/2026"))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo(BillingErrors.TRANSFER_ALREADY_ASSIGNED));
        verifyNoInteractions(paymentService);
    }

    @Test
    void assignRejectsUnknownTransferUnknownInvoiceAndAPaidInvoice() {
        UUID missing = UUID.randomUUID();
        when(transfers.findById(missing)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.assign(missing, "FV/1")).isInstanceOf(NotFoundException.class);

        BankTransfer t = transfer("TO_ASSIGN", "10");
        when(transfers.findById(t.getId())).thenReturn(Optional.of(t));
        when(invoices.findByNumber("KOR/1")).thenReturn(List.of(
                invoice(InvoiceKind.CORRECTION, InvoiceStatus.ISSUED, "-1", "-1", "0", NOW)));
        assertThatThrownBy(() -> service.assign(t.getId(), "KOR/1")).isInstanceOf(NotFoundException.class);

        when(invoices.findByNumber("FV/PAID")).thenReturn(List.of(
                invoice(InvoiceKind.GOODS, InvoiceStatus.PAID, "100", "123", "123", NOW)));
        assertThatThrownBy(() -> service.assign(t.getId(), "FV/PAID"))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo(BillingErrors.INVOICE_NOT_PAYABLE));
        assertThat(t.getStatus()).isEqualTo("TO_ASSIGN");
        verifyNoInteractions(paymentService);
    }

    // ----------------------------------------------------------------------------------------- manual refunds

    @Test
    void manualRefundsMapStatusAndMissingCard() {
        Refund todo = refund(Refund.TO_DO, null, null);
        Refund done = refund(Refund.REFUNDED, "4242", NOW);
        Refund processing = refund(Refund.PROCESSING, null, null);
        when(refunds.findByModeOrderByCreatedAtDesc("MANUAL")).thenReturn(List.of(todo, done, processing));

        List<FinanceDtos.ManualRefund> rows = service.manualRefunds();

        assertThat(rows).extracting(FinanceDtos.ManualRefund::status).containsExactly("TO_DO", "REFUNDED", "TO_DO");
        assertThat(rows).extracting(FinanceDtos.ManualRefund::cardLast4).containsExactly("", "4242", "");
        assertThat(rows).extracting(FinanceDtos.ManualRefund::refundedAt).containsExactly(null, NOW.toString(), null);
        assertThat(rows.get(0).amount()).isEqualTo("99.90");
    }

    @Test
    void executeResolvesTheRefundByIdOrByNumber() {
        Refund r = refund(Refund.REFUNDED, "", NOW);
        when(refundService.execute(r.getId(), officer.userId())).thenReturn(r);
        when(refunds.findByNumber("ZW/3/2026")).thenReturn(Optional.of(r));

        assertThat(service.execute(r.getId().toString()).status()).isEqualTo("REFUNDED");
        assertThat(service.execute("ZW/3/2026").number()).isEqualTo("ZW/3/2026");
        verify(refundService, org.mockito.Mockito.times(2)).execute(eq(r.getId()), eq(officer.userId()));

        when(refunds.findByNumber("ZW/404")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.execute("ZW/404")).isInstanceOf(NotFoundException.class);
    }

    // ----------------------------------------------------------------------------------------- helpers

    private static CommissionAccrual accrual(UUID seller, String period, String commission, UUID invoiceId, String kind) {
        CommissionAccrual a = new CommissionAccrual();
        a.setId(UUID.randomUUID());
        a.setOrderNumber("ZAM-" + period);
        a.setSellerCompanyId(seller);
        a.setSellerName("Stalex");
        a.setOrderNet(money("1516.67"));
        a.setRate(new BigDecimal("3.00"));
        a.setCommission(money(commission));
        a.setPeriod(period);
        a.setKind(kind);
        a.setInvoiceId(invoiceId);
        a.setAccruedAt(NOW);
        return a;
    }

    private static BankTransfer transfer(String status, String amount) {
        BankTransfer t = new BankTransfer();
        t.setId(UUID.randomUUID());
        t.setBookedAt(LocalDate.of(2026, 3, 16));
        t.setSenderAccount("PL61109010140000071219812874");
        t.setSenderName("Pomorze Bud");
        t.setTitle("FV/1/2026");
        t.setAmount(money(amount));
        t.setSuggestedInvoice("FV/1/2026");
        t.setOverpayment(money("0"));
        t.setStatus(status);
        t.setImportedAt(NOW.minusSeconds(86400));
        return t;
    }

    private static Refund refund(String status, String card, Instant refundedAt) {
        Refund r = new Refund();
        r.setId(UUID.randomUUID());
        r.setNumber("ZW/3/2026");
        r.setBasis("ZAM-1");
        r.setBasisKind("CANCELLED_ORDER");
        r.setBuyerName("Pomorze Bud");
        r.setAmount(money("99.9"));
        r.setCardLast4(card);
        r.setStatus(status);
        r.setRefundedAt(refundedAt);
        return r;
    }

}
