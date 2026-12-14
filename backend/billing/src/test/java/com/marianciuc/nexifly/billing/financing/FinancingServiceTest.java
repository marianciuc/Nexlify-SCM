package com.marianciuc.nexifly.billing.financing;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.billing.commission.CommissionCalculator;
import com.marianciuc.nexifly.billing.common.BillingErrors;
import com.marianciuc.nexifly.billing.company.CompanyDirectory;
import com.marianciuc.nexifly.billing.connect.TransferService;
import com.marianciuc.nexifly.billing.credit.CreditProfileService;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.invoice.InvoiceStatus;
import com.marianciuc.nexifly.billing.payment.OrderPayment;
import com.marianciuc.nexifly.billing.payment.OrderPaymentRepository;
import com.marianciuc.nexifly.billing.payment.PaymentRepository;
import com.marianciuc.nexifly.billing.payment.Settlement;
import com.marianciuc.nexifly.billing.payment.gateway.PaymentGateway;
import com.marianciuc.nexifly.billing.web.dto.InvoiceDtos;
import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static com.marianciuc.nexifly.billing.BillingFixtures.CLOCK;
import static com.marianciuc.nexifly.billing.BillingFixtures.NOW;
import static com.marianciuc.nexifly.billing.BillingFixtures.invoice;
import static com.marianciuc.nexifly.billing.BillingFixtures.login;
import static com.marianciuc.nexifly.billing.BillingFixtures.logout;
import static com.marianciuc.nexifly.billing.BillingFixtures.money;
import static com.marianciuc.nexifly.billing.BillingFixtures.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FinancingServiceTest {

    private final FinancingAgreementRepository agreements = mock(FinancingAgreementRepository.class);
    private final InvoiceRepository invoices = mock(InvoiceRepository.class);
    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final OrderPaymentRepository orderPayments = mock(OrderPaymentRepository.class);
    private final Settlement settlement = mock(Settlement.class);
    private final TransferService transfers = mock(TransferService.class);
    private final CreditProfileService credit = mock(CreditProfileService.class);
    private final CompanyDirectory companies = mock(CompanyDirectory.class);
    private final PaymentGateway gateway = mock(PaymentGateway.class);
    private final FinancingPartnerPort partner;
    private final UUID buyer = UUID.randomUUID();
    private final UUID seller = UUID.randomUUID();
    private final UUID orderId = UUID.randomUUID();

    FinancingServiceTest() {
        partner = new SimulatedFinancingPartner(props(true));
        login(user(buyer, "COMPANY_ADMIN"));
        when(credit.mine()).thenReturn(new InvoiceDtos.BuyerCreditProfile("LOW", true, "A", 48));
        when(agreements.findByBuyerCompanyIdOrderByCreatedAtDesc(buyer)).thenReturn(List.of());
        when(orderPayments.findByOrderIdAndStatusIn(any(), any())).thenReturn(List.of());
    }

    @AfterEach
    void tearDown() {
        logout();
    }

    private static FinancingProperties props(boolean enabled) {
        return new FinancingProperties(enabled, new BigDecimal("1.50"), new BigDecimal("2.50"), new BigDecimal("100000.00"),
                new BigDecimal("50000.00"), new BigDecimal("20000.00"), BigDecimal.ZERO, true, "http://ret");
    }

    private FinancingService service(boolean enabled) {
        return new FinancingService(agreements, invoices, payments, orderPayments, settlement, transfers, partner, credit, companies,
                props(enabled), gateway, CLOCK);
    }

    private List<Invoice> goodsInvoice(String gross) {
        Invoice goods = invoice(InvoiceKind.GOODS, InvoiceStatus.ISSUED, gross, gross, "0", NOW);
        goods.setOrderId(orderId);
        goods.setOrderNumber("ORD-1");
        goods.setBuyerCompanyId(buyer);
        goods.setIssuerCompanyId(seller);
        goods.setCommissionNet(money("20"));
        when(invoices.findByOrderIdOrderByKindAsc(orderId)).thenReturn(List.of(goods));
        when(invoices.lockByOrderId(orderId)).thenReturn(List.of(goods));
        return List.of(goods);
    }

    private FinancingAgreement outstanding(UUID company, String status) {
        FinancingAgreement a = new FinancingAgreement();
        a.setId(UUID.randomUUID());
        a.setOrderId(orderId);
        a.setOrderNumber("ORD-1");
        a.setBuyerCompanyId(company);
        a.setSellerCompanyId(seller);
        a.setAmount(money("500"));
        a.setStatus(status);
        a.setPartner("SIMULATED");
        a.setCreatedAt(NOW);
        a.setDueAt(NOW.plusSeconds(86400));
        when(agreements.findById(a.getId())).thenReturn(Optional.of(a));
        return a;
    }

    // ----------------------------------------------------------------------------- switch

    @Test
    void disabledFinancingAnswers404OnEveryEntryPoint() {
        FinancingService off = service(false);
        UUID id = UUID.randomUUID();
        for (Runnable call : List.<Runnable>of(() -> off.offer("x"), () -> off.create("x", 14, null), () -> off.repay(id),
                () -> off.simulateRepayment(id), () -> off.list("buyer"))) {
            assertThatThrownBy(call::run).isInstanceOfSatisfying(DomainException.class, e -> {
                assertThat(e.getCode()).isEqualTo(BillingErrors.FINANCING_DISABLED);
                assertThat(e.getHttpStatus().value()).isEqualTo(404);
            });
        }
    }

    // ----------------------------------------------------------------------------- offer / create

    @Test
    void offerShowsApprovedTermsWithFees() {
        goodsInvoice("1000.00");
        FinancingViews.Offer o = service(true).offer(orderId.toString());
        assertThat(o.eligible()).isTrue();
        assertThat(o.simulated()).isTrue();
        assertThat(o.terms()).extracting(FinancingViews.Term::termDays).containsExactly(14, 30);
        assertThat(o.terms().get(1).feeAmount()).isEqualTo("25.00");
    }

    @Test
    void offerExplainsADeclineByLimit() {
        goodsInvoice("150000.00");
        FinancingViews.Offer o = service(true).offer(orderId.toString());
        assertThat(o.eligible()).isFalse();
        assertThat(o.reason()).isEqualTo("LIMIT_EXCEEDED");
    }

    @Test
    void createBooksFinancingPaymentsAndPaysTheSellerNetOfCommissionAndFee() {
        List<Invoice> inv = goodsInvoice("1000.00");
        FinancingViews.AgreementView v = service(true).create(orderId.toString(), 30, "k1");
        assertThat(v.status()).isEqualTo("ACTIVE");
        assertThat(v.amount()).isEqualTo("1000.00");
        assertThat(v.feeAmount()).isEqualTo("25.00");
        BigDecimal commission = CommissionCalculator.shareOfPayment(money("20"), inv.get(0).getGross(), money("1000"));
        assertThat(new BigDecimal(v.sellerPayout())).isEqualByComparingTo(money("1000").subtract(commission).subtract(money("25")));
        verify(settlement).settle(any(), any(), any());
        verify(settlement).completeOrderIfPaid(orderId);
        verify(transfers).recordFinancingPayout(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void createIsIdempotentPerKey() {
        goodsInvoice("1000.00");
        FinancingAgreement existing = outstanding(buyer, "ACTIVE");
        existing.setTermDays(14);
        existing.setFeePct(money("1.5"));
        existing.setFeeAmount(money("7.5"));
        existing.setSellerPayout(money("400"));
        when(agreements.findByBuyerCompanyIdAndIdempotencyKey(buyer, "k")).thenReturn(Optional.of(existing));
        FinancingViews.AgreementView v = service(true).create(orderId.toString(), 14, "k");
        assertThat(v.id()).isEqualTo(existing.getId().toString());
        verify(settlement, never()).settle(any(), any(), any());
    }

    @Test
    void createDeclinesAnOverLimitAmountAndABadTerm() {
        goodsInvoice("150000.00");
        FinancingService s = service(true);
        assertThatThrownBy(() -> s.create(orderId.toString(), 30, null)).isInstanceOfSatisfying(DomainException.class,
                e -> assertThat(e.getCode()).isEqualTo(BillingErrors.FINANCING_DECLINED));
        assertThatThrownBy(() -> s.create(orderId.toString(), 7, null)).isInstanceOf(DomainException.class);
        verify(settlement, never()).settle(any(), any(), any());
    }

    @Test
    void createDeclinesWhenAPaymentIsInProgressOrAlreadyFinanced() {
        goodsInvoice("1000.00");
        when(orderPayments.findByOrderIdAndStatusIn(any(), any())).thenReturn(List.of(new OrderPayment()));
        assertThatThrownBy(() -> service(true).create(orderId.toString(), 14, null)).hasMessageContaining("PAYMENT_IN_PROGRESS");
        when(orderPayments.findByOrderIdAndStatusIn(any(), any())).thenReturn(List.of());
        FinancingAgreement a = outstanding(buyer, "ACTIVE");
        when(agreements.findByBuyerCompanyIdOrderByCreatedAtDesc(buyer)).thenReturn(List.of(a));
        assertThatThrownBy(() -> service(true).create(orderId.toString(), 14, null)).hasMessageContaining("ALREADY_FINANCED");
    }

    @Test
    void anotherCompanysOrderIsNotFound() {
        Invoice goods = invoice(InvoiceKind.GOODS, InvoiceStatus.ISSUED, "100", "100", "0", NOW);
        goods.setOrderId(orderId);
        goods.setBuyerCompanyId(UUID.randomUUID());
        when(invoices.findByOrderIdOrderByKindAsc(orderId)).thenReturn(List.of(goods));
        assertThatThrownBy(() -> service(true).offer(orderId.toString())).isInstanceOf(NotFoundException.class);
    }

    @Test
    void orderCanBeAddressedByNumber() {
        List<Invoice> inv = goodsInvoice("1000.00");
        when(invoices.findByOrderNumber("ORD-1")).thenReturn(inv);
        assertThat(service(true).offer("ORD-1").eligible()).isTrue();
    }

    // ----------------------------------------------------------------------------- repayment

    @Test
    void repayOnlyStartsAProviderPaymentAndNeverRepaysTheAgreement() {
        FinancingAgreement a = outstanding(buyer, "ACTIVE");
        when(gateway.createRepaymentCheckout(any())).thenReturn(new PaymentGateway.CheckoutSession("cs_1", "https://pay/cs_1", null));
        FinancingViews.AgreementView v = service(true).repay(a.getId());
        assertThat(v.status()).isEqualTo("ACTIVE");
        assertThat(a.getStatus()).isEqualTo("ACTIVE");
        assertThat(a.getRepaidAt()).isNull();
        assertThat(v.repaymentUrl()).isEqualTo("https://pay/cs_1");
        ArgumentCaptor<PaymentGateway.RepaymentRequest> req = ArgumentCaptor.forClass(PaymentGateway.RepaymentRequest.class);
        verify(gateway).createRepaymentCheckout(req.capture());
        assertThat(req.getValue().agreementId()).isEqualTo(a.getId());
        assertThat(req.getValue().amount()).isEqualByComparingTo("500");
    }

    @Test
    void repayOfAnOverdueAgreementStaysOverdue() {
        FinancingAgreement a = outstanding(buyer, "OVERDUE");
        when(gateway.createRepaymentCheckout(any())).thenReturn(new PaymentGateway.CheckoutSession("cs_2", null, null));
        FinancingViews.AgreementView v = service(true).repay(a.getId());
        assertThat(v.status()).isEqualTo("OVERDUE");
    }

    @Test
    void anotherCompanysAgreementIsNotFoundForRepayAndSimulate() {
        FinancingAgreement foreign = outstanding(UUID.randomUUID(), "ACTIVE");
        when(gateway.supportsSimulation()).thenReturn(true);
        FinancingService s = service(true);
        for (Runnable call : List.<Runnable>of(() -> s.repay(foreign.getId()), () -> s.simulateRepayment(foreign.getId()))) {
            assertThatThrownBy(call::run).isInstanceOfSatisfying(NotFoundException.class,
                    e -> assertThat(e.getCode()).isEqualTo(BillingErrors.FINANCING_AGREEMENT_NOT_FOUND));
        }
        verify(gateway, never()).createRepaymentCheckout(any());
        assertThat(foreign.getStatus()).isEqualTo("ACTIVE");
        assertThatThrownBy(() -> s.repay(UUID.randomUUID())).isInstanceOf(NotFoundException.class);
    }

    @Test
    void repayOfASettledAgreementIsAConflict() {
        FinancingAgreement a = outstanding(buyer, "REPAID");
        assertThatThrownBy(() -> service(true).repay(a.getId())).isInstanceOf(ConflictException.class);
    }

    @Test
    void simulationRepaysOnlyWithTheFakeGateway() {
        FinancingAgreement a = outstanding(buyer, "ACTIVE");
        when(gateway.supportsSimulation()).thenReturn(false);
        assertThatThrownBy(() -> service(true).simulateRepayment(a.getId())).isInstanceOfSatisfying(DomainException.class,
                e -> assertThat(e.getHttpStatus().value()).isEqualTo(404));
        assertThat(a.getStatus()).isEqualTo("ACTIVE");

        when(gateway.supportsSimulation()).thenReturn(true);
        FinancingViews.AgreementView v = service(true).simulateRepayment(a.getId());
        assertThat(v.status()).isEqualTo("REPAID");
        assertThat(a.getRepaidAt()).isEqualTo(NOW);
    }

    @Test
    void providerEventRepaysOnceAndIgnoresShortOrUnknownPayments() {
        FinancingAgreement a = outstanding(buyer, "OVERDUE");
        FinancingService s = service(true);
        s.repaidByProvider(a.getId(), money("100"));
        assertThat(a.getStatus()).isEqualTo("OVERDUE");
        s.repaidByProvider(UUID.randomUUID(), money("500"));
        s.repaidByProvider(a.getId(), money("500"));
        assertThat(a.getStatus()).isEqualTo("REPAID");
        Instant first = a.getRepaidAt();
        s.repaidByProvider(a.getId(), null);
        assertThat(a.getRepaidAt()).isEqualTo(first);
    }

    @Test
    void providerEventWithoutAmountRepays() {
        FinancingAgreement a = outstanding(buyer, "ACTIVE");
        service(true).repaidByProvider(a.getId(), null);
        assertThat(a.getStatus()).isEqualTo("REPAID");
    }

    // ----------------------------------------------------------------------------- listing / overdue

    @Test
    void listReturnsOwnAgreementsByRole() {
        FinancingAgreement a = outstanding(buyer, "ACTIVE");
        a.setTermDays(14);
        a.setFeePct(money("1.5"));
        a.setFeeAmount(money("7.5"));
        a.setSellerPayout(money("400"));
        when(agreements.findByBuyerCompanyIdOrderByCreatedAtDesc(buyer)).thenReturn(List.of(a));
        when(agreements.findBySellerCompanyIdOrderByCreatedAtDesc(buyer)).thenReturn(List.of());
        assertThat(service(true).list(null)).hasSize(1);
        assertThat(service(true).list("seller")).isEmpty();
    }

    @Test
    void overdueJobMarksOnlyDueActiveAgreements() {
        FinancingAgreement a = outstanding(buyer, "ACTIVE");
        when(agreements.findByStatusAndDueAtBefore(any(), any())).thenReturn(List.of(a));
        assertThat(service(true).markOverdue(NOW.plusSeconds(10 * 86400))).isEqualTo(1);
        assertThat(a.getStatus()).isEqualTo("OVERDUE");
        assertThat(a.getOverdueAt()).isEqualTo(NOW.plusSeconds(10 * 86400));
        verify(agreements, never()).save(any());
    }
}
