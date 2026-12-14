package com.marianciuc.nexifly.billing.connect;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.commission.CommissionCalculator;
import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.config.BillingProperties;
import com.marianciuc.nexifly.billing.payment.Payment;
import com.marianciuc.nexifly.billing.payment.PaymentRefunded;
import com.marianciuc.nexifly.billing.payment.PaymentSettled;
import com.marianciuc.nexifly.billing.payment.gateway.PaymentGateway;
import com.marianciuc.nexifly.billing.payment.gateway.StripePaymentGateway;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Seller transfers of "separate charges and transfers" (WS-8). A GOODS payment settled with the provider
 * ({@link PaymentSettled}) creates a PENDING {@link SellerTransfer} (payment minus the commission share) in the payment's
 * transaction; {@link #dispatch} sends it to the seller's connected account once it can receive transfers (after commit,
 * by the job, and when the account turns ready). A refund ({@link PaymentRefunded}) queues a proportional reversal.
 * The provider call runs between two short transactions; its idempotency key makes a retry safe.
 */
@Slf4j
@Service
public class TransferService {

    private static final int BATCH = 50;

    private final SellerTransferRepository transfers;
    private final SellerAccountRepository accounts;
    private final PaymentGateway gateway;
    private final BillingProperties props;
    private final ConnectProperties connect;
    private final Clock clock;
    private final TransactionTemplate tx;

    public TransferService(SellerTransferRepository transfers, SellerAccountRepository accounts, PaymentGateway gateway,
                           BillingProperties props, ConnectProperties connect, Clock clock,
                           PlatformTransactionManager txManager) {
        this.transfers = transfers;
        this.accounts = accounts;
        this.gateway = gateway;
        this.props = props;
        this.connect = connect;
        this.clock = clock;
        this.tx = new TransactionTemplate(txManager);
        // also used from afterCommit callbacks: the finished transaction must not be joined
        this.tx.setPropagationBehavior(TransactionTemplate.PROPAGATION_REQUIRES_NEW);
    }

    // ------------------------------------------------------------------------- events from payment

    @EventListener
    public void onSettled(PaymentSettled e) {
        if (e.method() != Payment.Method.STRIPE || !e.goods() || e.issuerCompanyId() == null
                || e.issuerCompanyId().equals(props.platform().companyId())
                || transfers.existsByPaymentIdAndKind(e.paymentId(), SellerTransfer.TRANSFER)) {
            return;
        }
        BigDecimal commission = CommissionCalculator.shareOfPayment(e.commissionNet(), e.invoiceGross(), e.amount());
        BigDecimal net = Amounts.scale(e.amount().subtract(commission));
        if (net.signum() <= 0) {
            return;
        }
        SellerTransfer t = new SellerTransfer();
        t.setId(UUID.randomUUID());
        t.setSellerCompanyId(e.issuerCompanyId());
        t.setKind(SellerTransfer.TRANSFER);
        t.setOrderId(e.orderId());
        t.setOrderNumber(e.orderNumber());
        t.setInvoiceId(e.invoiceId());
        t.setPaymentId(e.paymentId());
        t.setPaymentIntentId(e.paymentIntentId());
        t.setGateway(gateway.name());
        t.setAmount(net);
        t.setCommission(commission);
        t.setTransferGroup(e.orderId() == null ? null : StripePaymentGateway.transferGroup(e.orderId()));
        t.setCreatedAt(clock.instant());
        transfers.save(t);
        afterCommit(() -> dispatchQuietly(t.getId()));
    }

    @EventListener
    public void onRefunded(PaymentRefunded e) {
        transfers.findFirstByPaymentIdAndKind(e.paymentId(), SellerTransfer.TRANSFER).ifPresent(t -> {
            BigDecimal share = e.refunded().compareTo(e.paymentAmount()) >= 0 ? t.reversible()
                    : t.getAmount().multiply(e.refunded()).divide(e.paymentAmount(), 2, RoundingMode.HALF_UP);
            share = share.min(t.reversible());
            if (share.signum() <= 0) {
                return;
            }
            t.setReversePending(Amounts.scale(t.getReversePending().add(share)));
            transfers.save(t);
            afterCommit(() -> dispatchQuietly(t.getId()));
        });
    }

    // ------------------------------------------------------------------------- financing payouts

    /** The partner paid the seller at once: a PAID row with kind FINANCING (no provider call). */
    public SellerTransfer recordFinancingPayout(UUID sellerCompanyId, UUID orderId, String orderNumber, UUID paymentId,
                                                UUID agreementId, BigDecimal amount, BigDecimal commission,
                                                BigDecimal partnerFee, String partnerRef) {
        SellerTransfer t = new SellerTransfer();
        t.setId(UUID.randomUUID());
        t.setSellerCompanyId(sellerCompanyId);
        t.setKind(SellerTransfer.FINANCING);
        t.setOrderId(orderId);
        t.setOrderNumber(orderNumber);
        t.setPaymentId(paymentId);
        t.setAgreementId(agreementId);
        t.setGateway("partner");
        t.setAmount(Amounts.scale(amount));
        t.setCommission(Amounts.scale(commission));
        t.setPartnerFee(Amounts.scale(partnerFee));
        t.setStatus(SellerTransfer.PAID);
        t.setProviderTransferId(partnerRef);
        t.setCreatedAt(clock.instant());
        t.setTransferredAt(t.getCreatedAt());
        return transfers.save(t);
    }

    // ------------------------------------------------------------------------- dispatch

    /** Sends every open transfer / reversal (job). @return how many were handled */
    public int dispatchPending() {
        List<UUID> ids = tx.execute(s -> transfers.findOpenIds(connect.maxAttempts(), PageRequest.of(0, BATCH)));
        int done = 0;
        for (UUID id : ids == null ? List.<UUID>of() : ids) {
            if (dispatchQuietly(id)) {
                done++;
            }
        }
        return done;
    }

    /** The seller's account just became ready: send what waited for it. */
    public void dispatchSeller(UUID sellerCompanyId) {
        List<UUID> ids = tx.execute(s -> transfers.findOpenIdsOf(sellerCompanyId, connect.maxAttempts()));
        (ids == null ? List.<UUID>of() : ids).forEach(this::dispatchQuietly);
    }

    private boolean dispatchQuietly(UUID id) {
        try {
            return dispatch(id);
        } catch (RuntimeException e) {
            log.warn("transfer {} dispatch failed: {}", id, e.toString());
            return false;
        }
    }

    /** @return true when the provider accepted a transfer or a reversal */
    boolean dispatch(UUID id) {
        Plan plan = tx.execute(s -> plan(id));
        if (plan == null || plan.kind == Plan.Kind.NONE) {
            return false;
        }
        try {
            String providerId = plan.kind == Plan.Kind.SEND
                    ? gateway.createTransfer(new PaymentGateway.TransferRequest(id, plan.account, plan.amount,
                            plan.group, plan.paymentIntent, "Order " + plan.orderNumber)).providerTransferId()
                    : gateway.reverseTransfer(plan.providerTransferId, plan.amount, id + ":" + plan.reversedBefore);
            tx.executeWithoutResult(s -> complete(id, plan, providerId));
            return true;
        } catch (PaymentGateway.TransferFailedException e) {
            tx.executeWithoutResult(s -> failed(id, plan, e));
            return false;
        }
    }

    /** What to do with a transfer, decided under a transaction; {@code NONE} when nothing can be sent. */
    private record Plan(Kind kind, String account, BigDecimal amount, String group, String paymentIntent,
                        String orderNumber, String providerTransferId, BigDecimal reversedBefore) {
        enum Kind { NONE, SEND, REVERSE }
    }

    private Plan plan(UUID id) {
        SellerTransfer t = transfers.findById(id).orElse(null);
        if (t == null) {
            return null;
        }
        if (SellerTransfer.PAID.equals(t.getStatus()) && t.getReversePending().signum() > 0 && t.getProviderTransferId() != null) {
            return new Plan(Plan.Kind.REVERSE, null, t.getReversePending(), null, null, t.getOrderNumber(),
                    t.getProviderTransferId(), t.getReversedAmount());
        }
        if (!SellerTransfer.PENDING.equals(t.getStatus())) {
            return null;
        }
        BigDecimal send = Amounts.scale(t.getAmount().subtract(t.getReversePending()).subtract(t.getReversedAmount()));
        if (send.signum() <= 0) {
            t.setStatus(SellerTransfer.FAILED);
            t.setFailureCode("REFUNDED_BEFORE_TRANSFER");
            return null;
        }
        SellerAccount account = accounts.findById(t.getSellerCompanyId()).orElse(null);
        if (account == null || !account.ready() || !account.getGateway().equals(gateway.name())) {
            t.setFailureCode("ACCOUNT_NOT_READY");
            return null;
        }
        return new Plan(Plan.Kind.SEND, account.getAccountId(), send, t.getTransferGroup(), t.getPaymentIntentId(),
                t.getOrderNumber(), null, t.getReversedAmount());
    }

    private void complete(UUID id, Plan plan, String providerId) {
        SellerTransfer t = transfers.findById(id).orElseThrow();
        if (plan.kind == Plan.Kind.SEND) {
            // refunds that arrived before the money left are netted: the seller gets amount - queued reversals
            BigDecimal netted = t.getReversePending();
            t.setReversedAmount(Amounts.scale(t.getReversedAmount().add(netted)));
            t.setReversePending(Amounts.ZERO);
            t.setStatus(SellerTransfer.PAID);
            t.setProviderTransferId(providerId);
            t.setDestinationAccount(plan.account);
            t.setTransferredAt(clock.instant());
            t.setFailureCode(null);
        } else {
            t.setReversedAmount(Amounts.scale(t.getReversedAmount().add(plan.amount)));
            t.setReversePending(Amounts.max0(t.getReversePending().subtract(plan.amount)));
            t.setFailureCode(null);
        }
        transfers.save(t);
    }

    private void failed(UUID id, Plan plan, PaymentGateway.TransferFailedException e) {
        SellerTransfer t = transfers.findById(id).orElseThrow();
        t.setAttempts(t.getAttempts() + 1);
        t.setFailureCode(e.code());
        if (plan.kind == Plan.Kind.SEND && (e.permanent() || t.getAttempts() >= connect.maxAttempts())) {
            t.setStatus(SellerTransfer.FAILED);
        }
        transfers.save(t);
    }

    private static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }
}
