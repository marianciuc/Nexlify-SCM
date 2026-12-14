package com.marianciuc.nexifly.billing.financing;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.billing.commission.CommissionCalculator;
import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.common.BillingErrors;
import com.marianciuc.nexifly.billing.company.CompanyDirectory;
import com.marianciuc.nexifly.billing.connect.TransferService;
import com.marianciuc.nexifly.billing.credit.CreditProfileService;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.payment.OrderPayment;
import com.marianciuc.nexifly.billing.payment.OrderPaymentRepository;
import com.marianciuc.nexifly.billing.payment.Payment;
import com.marianciuc.nexifly.billing.payment.PaymentRepository;
import com.marianciuc.nexifly.billing.payment.Settlement;
import com.marianciuc.nexifly.billing.payment.gateway.PaymentGateway;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Deferred payment ("kup teraz, zapłać później", WS-8) over the SIMULATED partner. The partner finances the buyer's whole
 * outstanding balance of an order: both invoices are booked as paid with method FINANCING (the order moves on), the seller
 * receives goods - commission - partner fee at once, the buyer owes the partner for 14 or 30 days. All reads and actions
 * are scoped to the JWT company (buyer or seller); another company's order or agreement is a 404.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FinancingService {

    static final List<Integer> TERMS = List.of(14, 30);

    private final FinancingAgreementRepository agreements;
    private final InvoiceRepository invoices;
    private final PaymentRepository payments;
    private final OrderPaymentRepository orderPayments;
    private final Settlement settlement;
    private final TransferService transfers;
    private final FinancingPartnerPort partner;
    private final CreditProfileService credit;
    private final CompanyDirectory companies;
    private final FinancingProperties props;
    private final PaymentGateway gateway;
    private final Clock clock;

    @Transactional(readOnly = true)
    public FinancingViews.Offer offer(String orderRef) {
        requireEnabled();
        UUID buyer = TenantContext.requireCompanyId();
        Quote quote = quote(orderRef, buyer, false);
        Instant now = clock.instant();
        List<FinancingViews.Term> terms = TERMS.stream().map(d -> new FinancingViews.Term(d, Amounts.str(props.feePct(d)),
                Amounts.str(Amounts.percentOf(quote.amount, props.feePct(d))), now.plus(d, ChronoUnit.DAYS).toString())).toList();
        String reason = quote.blocker != null ? quote.blocker : quote.decision.reason();
        return new FinancingViews.Offer(reason == null, reason, Amounts.str(quote.amount), Amounts.str(quote.decision.limit()),
                Amounts.str(quote.decision.available()), quote.tier, terms, true);
    }

    /** Idempotent per {@code Idempotency-Key}; declines with 422 FINANCING_DECLINED. */
    @Transactional
    public FinancingViews.AgreementView create(String orderRef, int termDays, String idempotencyKey) {
        requireEnabled();
        CurrentUser user = TenantContext.require();
        UUID buyer = TenantContext.requireCompanyId();
        if (!TERMS.contains(termDays)) {
            throw new DomainException(BillingErrors.FINANCING_DECLINED, HttpStatus.UNPROCESSABLE_ENTITY, "Term must be 14 or 30 days");
        }
        if (idempotencyKey != null) {
            Optional<FinancingAgreement> existing = agreements.findByBuyerCompanyIdAndIdempotencyKey(buyer, idempotencyKey);
            if (existing.isPresent()) {
                return view(existing.get());
            }
        }
        Quote q = quote(orderRef, buyer, true);
        String declined = q.blocker != null ? q.blocker : q.decision.reason();
        if (declined != null) {
            throw new DomainException(BillingErrors.FINANCING_DECLINED, HttpStatus.UNPROCESSABLE_ENTITY, declined);
        }
        Instant now = clock.instant();
        BigDecimal feePct = props.feePct(termDays);
        BigDecimal fee = Amounts.percentOf(q.amount, feePct);
        Invoice goods = q.goods;
        BigDecimal goodsAmount = goods.balance();
        BigDecimal commission = CommissionCalculator.shareOfPayment(goods.getCommissionNet(), goods.getGross(), goodsAmount);
        BigDecimal sellerPayout = Amounts.scale(goodsAmount.subtract(commission).subtract(fee));
        if (sellerPayout.signum() <= 0) {
            throw new DomainException(BillingErrors.FINANCING_DECLINED, HttpStatus.UNPROCESSABLE_ENTITY, "NOT_ELIGIBLE");
        }
        FinancingAgreement a = new FinancingAgreement();
        a.setId(UUID.randomUUID());
        a.setOrderId(goods.getOrderId());
        a.setOrderNumber(goods.getOrderNumber());
        a.setBuyerCompanyId(buyer);
        a.setSellerCompanyId(goods.getIssuerCompanyId());
        a.setBuyerName(goods.getBuyerName() == null ? "" : goods.getBuyerName());
        a.setSellerName(goods.getSellerName() == null ? "" : goods.getSellerName());
        a.setAmount(q.amount);
        a.setTermDays(termDays);
        a.setFeePct(Amounts.scale(feePct));
        a.setFeeAmount(fee);
        a.setSellerPayout(sellerPayout);
        a.setPartner(partner.name());
        a.setPartnerRef(partner.disburse(a.getId(), goods.getIssuerCompanyId(), sellerPayout));
        a.setIdempotencyKey(idempotencyKey);
        a.setCreatedBy(user.userId());
        a.setCreatedAt(now);
        a.setDueAt(now.plus(termDays, ChronoUnit.DAYS));
        agreements.save(a);

        UUID goodsPaymentId = null;
        for (Invoice inv : q.open) {
            Payment p = new Payment();
            p.setId(UUID.randomUUID());
            p.setInvoiceId(inv.getId());
            p.setMethod(Payment.Method.FINANCING);
            p.setChannel("deferred");
            p.setAmount(inv.balance());
            p.setStatus(Payment.Status.PENDING);
            p.setCreatedAt(now);
            payments.save(p);
            if (inv == goods) {
                goodsPaymentId = p.getId();
            }
            settlement.settle(inv, p, now);
        }
        settlement.completeOrderIfPaid(goods.getOrderId());
        transfers.recordFinancingPayout(goods.getIssuerCompanyId(), goods.getOrderId(), goods.getOrderNumber(), goodsPaymentId,
                a.getId(), sellerPayout, commission, fee, a.getPartnerRef());
        return view(a);
    }

    @Transactional(readOnly = true)
    public List<FinancingViews.AgreementView> list(String role) {
        requireEnabled();
        UUID company = TenantContext.requireCompanyId();
        return ("seller".equalsIgnoreCase(role) ? agreements.findBySellerCompanyIdOrderByCreatedAtDesc(company)
                : agreements.findByBuyerCompanyIdOrderByCreatedAtDesc(company)).stream().map(this::view).toList();
    }

    /**
     * The buyer starts repaying: a provider payment is created (metadata.agreementId). The agreement stays ACTIVE / OVERDUE —
     * it becomes REPAID only when the provider's verified event arrives ({@link #repaidByProvider}) or, with the fake
     * gateway on the stand, through {@link #simulateRepayment}. Calling this alone never changes the status.
     */
    @Transactional
    public FinancingViews.AgreementView repay(UUID id) {
        requireEnabled();
        FinancingAgreement a = ownOutstanding(id);
        PaymentGateway.CheckoutSession session = gateway.createRepaymentCheckout(new PaymentGateway.RepaymentRequest(a.getId(),
                a.getOrderNumber(), a.getAmount(), TenantContext.require().email(), clock.instant().plus(30, ChronoUnit.MINUTES),
                returnUrl(a), returnUrl(a)));
        a.setRepaySessionId(session.sessionId());
        a.setRepayUrl(session.url());
        return view(a);
    }

    /** Fake gateway only: the stand's "pay" button reports the repayment like the provider's webhook would. */
    @Transactional
    public FinancingViews.AgreementView simulateRepayment(UUID id) {
        requireEnabled();
        if (!gateway.supportsSimulation()) {
            throw new DomainException(BillingErrors.SIMULATION_DISABLED, HttpStatus.NOT_FOUND,
                    "Repayment simulation is only available with the fake gateway");
        }
        FinancingAgreement a = ownOutstanding(id);
        markRepaid(a);
        return view(a);
    }

    /** The provider confirmed the repayment payment (verified webhook). Idempotent; unknown / settled agreements are ignored. */
    @Transactional
    public void repaidByProvider(UUID agreementId, BigDecimal paid) {
        agreements.findById(agreementId).filter(FinancingAgreement::outstanding).ifPresentOrElse(a -> {
            if (paid != null && paid.compareTo(a.getAmount()) < 0) {
                log.warn("repayment of agreement {} is short: {} < {}", agreementId, paid, a.getAmount());
                return;
            }
            markRepaid(a);
        }, () -> log.info("repayment event for settled/unknown agreement {} ignored", agreementId));
    }

    private void markRepaid(FinancingAgreement a) {
        partner.collect(a.getId(), a.getAmount());
        a.setStatus(FinancingAgreement.REPAID);
        a.setRepaidAt(clock.instant());
    }

    private FinancingAgreement ownOutstanding(UUID id) {
        UUID buyer = TenantContext.requireCompanyId();
        FinancingAgreement a = agreements.findById(id).filter(x -> buyer.equals(x.getBuyerCompanyId()))
                .orElseThrow(() -> new NotFoundException(BillingErrors.FINANCING_AGREEMENT_NOT_FOUND, "Agreement " + id));
        if (!a.outstanding()) {
            throw new ConflictException(BillingErrors.FINANCING_INVALID_STATE, "Agreement is " + a.getStatus());
        }
        return a;
    }

    private String returnUrl(FinancingAgreement a) {
        return props.returnUrl() + (props.returnUrl().contains("?") ? "&" : "?") + "agreement=" + a.getId();
    }

    private void requireEnabled() {
        if (!props.enabled()) {
            throw new DomainException(BillingErrors.FINANCING_DISABLED, HttpStatus.NOT_FOUND, "Deferred payment is not enabled");
        }
    }

    /** ACTIVE agreements past their due date become OVERDUE. @return how many */
    @Transactional
    public int markOverdue(Instant asOf) {
        List<FinancingAgreement> due = agreements.findByStatusAndDueAtBefore(FinancingAgreement.ACTIVE, asOf);
        due.forEach(a -> {
            a.setStatus(FinancingAgreement.OVERDUE);
            a.setOverdueAt(asOf);
        });
        return due.size();
    }

    // ------------------------------------------------------------------------- internals

    /** What would be financed and the partner's decision; {@code blocker} = a reason before the partner is asked. */
    private record Quote(List<Invoice> open, Invoice goods, BigDecimal amount, String tier,
                         FinancingPartnerPort.Decision decision, String blocker) {
    }

    private Quote quote(String orderRef, UUID buyer, boolean lock) {
        List<Invoice> mine = orderInvoicesOfBuyer(orderRef, buyer, lock);
        List<Invoice> open = mine.stream().filter(Invoice::acceptsPayments).filter(i -> i.balance().signum() > 0)
                .sorted(java.util.Comparator.comparing((Invoice i) -> i.getKind() == InvoiceKind.TRANSPORT ? 0 : 1)).toList();
        Invoice goods = open.stream().filter(i -> i.getKind() == InvoiceKind.GOODS).findFirst().orElse(null);
        BigDecimal amount = open.stream().map(Invoice::balance).reduce(Amounts.ZERO, BigDecimal::add);
        List<FinancingAgreement> own = agreements.findByBuyerCompanyIdOrderByCreatedAtDesc(buyer);
        Instant now = clock.instant();
        BigDecimal exposure = own.stream().filter(FinancingAgreement::outstanding).map(FinancingAgreement::getAmount)
                .reduce(Amounts.ZERO, BigDecimal::add);
        boolean overdue = own.stream().anyMatch(a -> FinancingAgreement.OVERDUE.equals(a.getStatus())
                || (FinancingAgreement.ACTIVE.equals(a.getStatus()) && a.getDueAt().isBefore(now)));
        String tier = credit.mine().tier();
        FinancingPartnerPort.Decision decision = partner.assess(buyer, tier, amount, exposure, overdue);
        String blocker = null;
        if (goods == null) {
            blocker = "NOTHING_TO_FINANCE";
        } else if (!orderPayments.findByOrderIdAndStatusIn(goods.getOrderId(),
                List.of(OrderPayment.PENDING, OrderPayment.PROCESSING)).isEmpty()) {
            blocker = "PAYMENT_IN_PROGRESS";
        } else if (agreements.findByBuyerCompanyIdOrderByCreatedAtDesc(buyer).stream()
                .anyMatch(a -> a.outstanding() && goods.getOrderId().equals(a.getOrderId()))) {
            blocker = "ALREADY_FINANCED";
        }
        return new Quote(open, goods, amount, tier, decision, blocker);
    }

    private List<Invoice> orderInvoicesOfBuyer(String orderRef, UUID buyer, boolean lock) {
        List<Invoice> found;
        try {
            UUID orderId = UUID.fromString(orderRef);
            found = lock ? invoices.lockByOrderId(orderId) : invoices.findByOrderIdOrderByKindAsc(orderId);
        } catch (IllegalArgumentException e) {
            List<Invoice> byNumber = invoices.findByOrderNumber(orderRef);
            found = byNumber.isEmpty() ? byNumber : lock ? invoices.lockByOrderId(byNumber.getFirst().getOrderId())
                    : invoices.findByOrderIdOrderByKindAsc(byNumber.getFirst().getOrderId());
        }
        List<Invoice> mine = found.stream()
                .filter(i -> (i.getKind() == InvoiceKind.GOODS || i.getKind() == InvoiceKind.TRANSPORT) && i.getTransferId() == null)
                .filter(i -> buyer.equals(i.getBuyerCompanyId()))
                .toList();
        if (mine.isEmpty()) {
            throw new NotFoundException("Order " + orderRef);
        }
        return mine;
    }

    private FinancingViews.AgreementView view(FinancingAgreement a) {
        return new FinancingViews.AgreementView(a.getId().toString(), a.getOrderId().toString(), a.getOrderNumber(),
                a.getBuyerName(), a.getSellerName(), Amounts.str(a.getAmount()), a.getTermDays(), Amounts.str(a.getFeePct()),
                Amounts.str(a.getFeeAmount()), Amounts.str(a.getSellerPayout()), a.getStatus(), a.getPartner(),
                a.getCreatedAt().toString(), a.getDueAt().toString(), a.getOverdueAt() == null ? null : a.getOverdueAt().toString(),
                a.getRepaidAt() == null ? null : a.getRepaidAt().toString(),
                "SIMULATED".equals(a.getPartner()), a.getRepayUrl(), a.getRepayUrl() == null && a.getRepaySessionId() != null
                && gateway.supportsSimulation());
    }
}
