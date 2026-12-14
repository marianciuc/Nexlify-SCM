package com.marianciuc.nexifly.billing.connect;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.billing.event.PaymentSettled;
import com.marianciuc.nexifly.billing.event.RefundCompleted;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.invoice.InvoiceStatus;
import com.marianciuc.nexifly.billing.payment.Payment;
import com.marianciuc.nexifly.billing.payment.PaymentRepository;
import com.marianciuc.nexifly.billing.payment.Refund;
import com.marianciuc.nexifly.billing.payment.RefundRepository;
import com.marianciuc.nexifly.billing.payment.gateway.PaymentGateway;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.PlatformTransactionManager;

import static com.marianciuc.nexifly.billing.BillingFixtures.CLOCK;
import static com.marianciuc.nexifly.billing.BillingFixtures.NOW;
import static com.marianciuc.nexifly.billing.BillingFixtures.invoice;
import static com.marianciuc.nexifly.billing.BillingFixtures.payment;
import static com.marianciuc.nexifly.billing.BillingFixtures.PLATFORM;
import static com.marianciuc.nexifly.billing.BillingFixtures.money;
import static com.marianciuc.nexifly.billing.BillingFixtures.props;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TransferServiceTest {

    private final SellerTransferRepository transfers = mock(SellerTransferRepository.class);
    private final SellerAccountRepository accounts = mock(SellerAccountRepository.class);
    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final InvoiceRepository invoices = mock(InvoiceRepository.class);
    private final RefundRepository refunds = mock(RefundRepository.class);
    private final PaymentGateway gateway = mock(PaymentGateway.class);
    private final ConnectProperties connect = new ConnectProperties("http://r", "http://f", 3);
    private final TransferService service = new TransferService(transfers, accounts, payments, invoices, refunds, gateway, props(), connect, CLOCK,
            mock(PlatformTransactionManager.class));
    private final UUID seller = UUID.randomUUID();
    private final UUID orderId = UUID.randomUUID();

    TransferServiceTest() {
        when(gateway.name()).thenReturn("stripe");
        when(transfers.save(any(SellerTransfer.class))).thenAnswer(i -> i.getArgument(0));
    }

    /** A settled payment of the given shape, as the listener will find it in the repositories. */
    private PaymentSettled settled(Payment.Method method, boolean goods, UUID issuer, String amount, String commission) {
        Invoice inv = invoice(goods ? InvoiceKind.GOODS : InvoiceKind.TRANSPORT, InvoiceStatus.PAID, "1000", "1230", "1230", NOW);
        inv.setOrderId(orderId);
        inv.setOrderNumber("ZAM-1");
        inv.setIssuerCompanyId(issuer);
        inv.setCommissionNet(commission == null ? null : money(commission));
        Payment p = payment(inv.getId(), method, Payment.Status.SUCCEEDED, amount, NOW);
        p.setStripePaymentIntentId("pi_1");
        when(payments.findById(p.getId())).thenReturn(Optional.of(p));
        when(invoices.findById(inv.getId())).thenReturn(Optional.of(inv));
        return new PaymentSettled(p.getId());
    }

    private SellerAccount account(boolean ready, String gw) {
        SellerAccount a = new SellerAccount();
        a.setCompanyId(seller);
        a.setGateway(gw);
        a.setAccountId("acct_1");
        a.setTransfersEnabled(ready);
        return a;
    }

    private SellerTransfer pending(String amount) {
        SellerTransfer t = new SellerTransfer();
        t.setId(UUID.randomUUID());
        t.setSellerCompanyId(seller);
        t.setAmount(money(amount));
        t.setOrderNumber("ZAM-1");
        t.setTransferGroup("order-" + orderId);
        t.setPaymentIntentId("pi_1");
        when(transfers.findById(t.getId())).thenReturn(Optional.of(t));
        return t;
    }

    @Test
    void settledStripeGoodsPaymentCreatesAPendingTransferNetOfCommission() {
        when(accounts.findById(seller)).thenReturn(Optional.empty());
        service.onSettled(settled(Payment.Method.STRIPE, true, seller, "1230", "30"));

        ArgumentCaptor<SellerTransfer> saved = ArgumentCaptor.forClass(SellerTransfer.class);
        verify(transfers).save(saved.capture());
        assertThat(saved.getValue().getAmount()).isEqualByComparingTo("1200.00");
        assertThat(saved.getValue().getCommission()).isEqualByComparingTo("30.00");
        assertThat(saved.getValue().getTransferGroup()).isEqualTo("order-" + orderId);
        assertThat(saved.getValue().getStatus()).isEqualTo(SellerTransfer.PENDING);
    }

    @Test
    void otherPaymentsAreIgnored() {
        service.onSettled(settled(Payment.Method.BANK_TRANSFER, true, seller, "10", null));
        service.onSettled(settled(Payment.Method.FINANCING, true, seller, "10", null));
        service.onSettled(settled(Payment.Method.STRIPE, false, PLATFORM, "10", null));
        service.onSettled(settled(Payment.Method.STRIPE, true, PLATFORM, "10", null));
        service.onSettled(settled(Payment.Method.STRIPE, true, null, "10", null));
        PaymentSettled consumed = settled(Payment.Method.STRIPE, true, seller, "10", null);
        when(transfers.existsByPaymentIdAndKind(consumed.paymentId(), SellerTransfer.TRANSFER)).thenReturn(true);
        service.onSettled(consumed);
        service.onSettled(new PaymentSettled(UUID.randomUUID())); // unknown payment
        service.onSettled(settled(Payment.Method.STRIPE, true, seller, "10", "1230")); // commission eats the payment
        verify(transfers, never()).save(any());
    }

    @Test
    void readyAccountGetsTheTransferWithItsGroupAndIntent() {
        SellerTransfer t = pending("100.00");
        when(accounts.findById(seller)).thenReturn(Optional.of(account(true, "stripe")));
        when(gateway.createTransfer(any())).thenReturn(new PaymentGateway.TransferResult("tr_1"));

        assertThat(service.dispatch(t.getId())).isTrue();

        ArgumentCaptor<PaymentGateway.TransferRequest> req = ArgumentCaptor.forClass(PaymentGateway.TransferRequest.class);
        verify(gateway).createTransfer(req.capture());
        assertThat(req.getValue().destinationAccount()).isEqualTo("acct_1");
        assertThat(req.getValue().transferGroup()).isEqualTo("order-" + orderId);
        assertThat(req.getValue().sourcePaymentIntent()).isEqualTo("pi_1");
        assertThat(t.getStatus()).isEqualTo(SellerTransfer.PAID);
        assertThat(t.getProviderTransferId()).isEqualTo("tr_1");
        assertThat(t.getDestinationAccount()).isEqualTo("acct_1");
    }

    @Test
    void transferWaitsWhileTheAccountIsMissingNotReadyOrFromAnotherGateway() {
        SellerTransfer t = pending("100.00");
        when(accounts.findById(seller)).thenReturn(Optional.empty());
        assertThat(service.dispatch(t.getId())).isFalse();
        assertThat(t.getFailureCode()).isEqualTo("ACCOUNT_NOT_READY");

        when(accounts.findById(seller)).thenReturn(Optional.of(account(false, "stripe")));
        assertThat(service.dispatch(t.getId())).isFalse();
        when(accounts.findById(seller)).thenReturn(Optional.of(account(true, "fake")));
        assertThat(service.dispatch(t.getId())).isFalse();
        verify(gateway, never()).createTransfer(any());
        assertThat(t.getStatus()).isEqualTo(SellerTransfer.PENDING);
    }

    @Test
    void unknownAndAlreadyPaidTransfersAreSkipped() {
        assertThat(service.dispatch(UUID.randomUUID())).isFalse();
        SellerTransfer paid = pending("10");
        paid.setStatus(SellerTransfer.PAID);
        assertThat(service.dispatch(paid.getId())).isFalse();
    }

    @Test
    void permanentFailureMarksFailedTransientRetriesUntilTheLimit() {
        SellerTransfer t = pending("100.00");
        when(accounts.findById(seller)).thenReturn(Optional.of(account(true, "stripe")));
        when(gateway.createTransfer(any())).thenThrow(new PaymentGateway.TransferFailedException("X", false, "boom"));
        service.dispatch(t.getId());
        assertThat(t.getStatus()).isEqualTo(SellerTransfer.PENDING);
        assertThat(t.getAttempts()).isEqualTo(1);
        service.dispatch(t.getId());
        service.dispatch(t.getId());
        assertThat(t.getStatus()).isEqualTo(SellerTransfer.FAILED);

        SellerTransfer p = pending("100.00");
        org.mockito.Mockito.doThrow(new PaymentGateway.TransferFailedException("INVALID", true, "no")).when(gateway).createTransfer(any());
        service.dispatch(p.getId());
        assertThat(p.getStatus()).isEqualTo(SellerTransfer.FAILED);
        assertThat(p.getFailureCode()).isEqualTo("INVALID");
    }

    @Test
    void refundQueuedBeforeSendingIsNettedAndFullyRefundedTransferFails() {
        SellerTransfer t = pending("100.00");
        t.setReversePending(money("40"));
        when(accounts.findById(seller)).thenReturn(Optional.of(account(true, "stripe")));
        when(gateway.createTransfer(any())).thenReturn(new PaymentGateway.TransferResult("tr_2"));
        service.dispatch(t.getId());
        ArgumentCaptor<PaymentGateway.TransferRequest> req = ArgumentCaptor.forClass(PaymentGateway.TransferRequest.class);
        verify(gateway).createTransfer(req.capture());
        assertThat(req.getValue().amount()).isEqualByComparingTo("60.00");
        assertThat(t.getReversedAmount()).isEqualByComparingTo("40.00");
        assertThat(t.getReversePending()).isEqualByComparingTo("0.00");
        assertThat(t.net()).isEqualByComparingTo("60.00");

        SellerTransfer all = pending("50.00");
        all.setReversePending(money("50"));
        service.dispatch(all.getId());
        assertThat(all.getStatus()).isEqualTo(SellerTransfer.FAILED);
        assertThat(all.getFailureCode()).isEqualTo("REFUNDED_BEFORE_TRANSFER");
    }

    private Payment refunded(String amount, String refundedSoFar, String stripeRefundId, SellerTransfer t) {
        Payment p = payment(UUID.randomUUID(), Payment.Method.STRIPE, Payment.Status.SUCCEEDED, amount, NOW);
        p.addRefund(money(refundedSoFar));
        Refund r = new Refund();
        r.setPaymentId(p.getId());
        when(refunds.findFirstByStripeRefundId(stripeRefundId)).thenReturn(Optional.of(r));
        when(payments.findById(p.getId())).thenReturn(Optional.of(p));
        when(transfers.findFirstByPaymentIdAndKind(p.getId(), SellerTransfer.TRANSFER)).thenReturn(Optional.ofNullable(t));
        return p;
    }

    @Test
    void refundOfAPaidTransferIsReversedProportionallyAndOnlyOnce() {
        SellerTransfer t = pending("1200.00");
        t.setStatus(SellerTransfer.PAID);
        t.setProviderTransferId("tr_9");
        Payment p = refunded("1230", "615", "re_1", t);
        when(gateway.reverseTransfer(anyString(), any(), anyString())).thenReturn("trr_1");

        // no transaction is active in the test: the reversal is sent at once
        service.onRefundCompleted(new RefundCompleted(orderId, money("615"), "re_1"));
        verify(gateway).reverseTransfer(org.mockito.ArgumentMatchers.eq("tr_9"), org.mockito.ArgumentMatchers.eq(money("600.00")), anyString());
        assertThat(t.getReversedAmount()).isEqualByComparingTo("600.00");
        assertThat(t.getReversePending()).isEqualByComparingTo("0.00");

        service.onRefundCompleted(new RefundCompleted(orderId, money("615"), "re_1")); // a repeated event reverses nothing more
        verify(gateway, org.mockito.Mockito.times(1)).reverseTransfer(anyString(), any(), anyString());

        // the rest of the payment is refunded: the rest of the transfer is claimed
        p.addRefund(money("615"));
        service.onRefundCompleted(new RefundCompleted(orderId, money("615"), "re_1"));
        assertThat(t.getReversedAmount()).isEqualByComparingTo("1200.00");
    }

    @Test
    void failedReversalStaysPendingAndCountsTheAttempt() {
        SellerTransfer t = pending("1200.00");
        t.setStatus(SellerTransfer.PAID);
        t.setProviderTransferId("tr_9");
        refunded("1230", "1230", "re_2", t);
        org.mockito.Mockito.doThrow(new PaymentGateway.TransferFailedException("R", true, "no")).when(gateway)
                .reverseTransfer(anyString(), any(), anyString());
        service.onRefundCompleted(new RefundCompleted(orderId, money("1230"), "re_2"));
        assertThat(t.getReversePending()).isEqualByComparingTo("1200.00");
        assertThat(t.getReversedAmount()).isEqualByComparingTo("0.00");
        assertThat(t.getAttempts()).isEqualTo(1);
        assertThat(t.getStatus()).isEqualTo(SellerTransfer.PAID);
    }

    @Test
    void refundWithoutProviderRefundOrTransferOrAnythingLeftChangesNothing() {
        service.onRefundCompleted(new RefundCompleted(orderId, money("1"), null));
        service.onRefundCompleted(new RefundCompleted(orderId, money("1"), "re_unknown"));
        refunded("10", "1", "re_none", null);
        service.onRefundCompleted(new RefundCompleted(orderId, money("1"), "re_none"));
        SellerTransfer t = pending("10.00");
        t.setReversedAmount(money("10"));
        refunded("10", "5", "re_done", t);
        service.onRefundCompleted(new RefundCompleted(orderId, money("5"), "re_done"));
        verify(transfers, never()).save(any());
    }

    @Test
    void batchDispatchCountsAcceptedOnesAndSwallowsErrors() {
        SellerTransfer ok = pending("10.00");
        UUID broken = UUID.randomUUID();
        when(transfers.findOpenIds(anyInt(), any(Pageable.class))).thenReturn(List.of(ok.getId(), broken));
        when(transfers.findById(broken)).thenThrow(new IllegalStateException("db down"));
        when(accounts.findById(seller)).thenReturn(Optional.of(account(true, "stripe")));
        when(gateway.createTransfer(any())).thenReturn(new PaymentGateway.TransferResult("tr_3"));

        assertThat(service.dispatchPending()).isEqualTo(1);

        SellerTransfer again = pending("10.00");
        when(transfers.findOpenIdsOf(seller, 3)).thenReturn(List.of(again.getId()));
        service.dispatchSeller(seller);
        assertThat(again.getStatus()).isEqualTo(SellerTransfer.PAID);
    }

    @Test
    void financingPayoutIsRecordedAsPaid() {
        SellerTransfer t = service.recordFinancingPayout(seller, orderId, "ZAM-1", UUID.randomUUID(), UUID.randomUUID(),
                money("900"), money("30"), money("45"), "sim-1");
        assertThat(t.getKind()).isEqualTo(SellerTransfer.FINANCING);
        assertThat(t.getStatus()).isEqualTo(SellerTransfer.PAID);
        assertThat(t.getPartnerFee()).isEqualByComparingTo("45.00");
        assertThat(t.getTransferredAt()).isEqualTo(t.getCreatedAt());
    }
}
