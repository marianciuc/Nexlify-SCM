package com.marianciuc.nexifly.billing.payment;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.common.BillingErrors;
import com.marianciuc.nexifly.billing.config.BillingProperties;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceLookup;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.messaging.BillingEventPublisher;
import com.marianciuc.nexifly.billing.payment.gateway.PaymentGateway;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.commons.error.ForbiddenException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Payments (vault 11 §4.2–§4.4a): order checkout over GOODS + TRANSPORT (partial allowed, TRANSPORT first), bank
 * transfers registered by the receiving side, gateway outcomes (webhook / simulation) and late payments.
 */
@Slf4j
@Service
public class PaymentService {

    /** Roles of the issuing side allowed to register a bank transfer (vault 11 §4.3, §9). */
    private static final Set<String> SELLER_FINANCE_ROLES = Set.of("SALES_MANAGER", "COMPANY_FINANCE", "COMPANY_ADMIN");
    private static final Set<String> PLATFORM_FINANCE_ROLES = Set.of("FINANCE_OFFICER", "PLATFORM_MODERATOR", "PLATFORM_ADMIN");

    private final InvoiceRepository invoices;
    private final InvoiceLookup lookup;
    private final OrderPaymentRepository orderPayments;
    private final PaymentRepository payments;
    private final PaymentGateway gateway;
    private final PaymentSessions sessions;
    private final Settlement settlement;
    private final RefundService refunds;
    private final BillingEventPublisher events;
    private final BillingProperties props;
    private final Clock clock;
    private final TransactionTemplate tx;

    public PaymentService(InvoiceRepository invoices, InvoiceLookup lookup, OrderPaymentRepository orderPayments,
                          PaymentRepository payments, PaymentGateway gateway, PaymentSessions sessions,
                          Settlement settlement, RefundService refunds, BillingEventPublisher events,
                          BillingProperties props, Clock clock, PlatformTransactionManager txManager) {
        this.invoices = invoices;
        this.lookup = lookup;
        this.orderPayments = orderPayments;
        this.payments = payments;
        this.gateway = gateway;
        this.sessions = sessions;
        this.settlement = settlement;
        this.refunds = refunds;
        this.events = events;
        this.props = props;
        this.clock = clock;
        this.tx = new TransactionTemplate(txManager);
    }

    // ------------------------------------------------------------------------- buyer: pay the order

    public record Created(OrderPayment payment, boolean replayed) {
    }

    /**
     * DLG-108 "Przejdź do płatności". Idempotent per click ({@code Idempotency-Key}, IK*). The payment and its
     * allocations are committed before the gateway is called, so a fast webhook finds them by {@code paymentId}.
     */
    public Created createOrderPayment(String orderRef, BigDecimal amount, String method, String idempotencyKey,
                                      String payerEmail) {
        CurrentUser user = TenantContext.require();
        UUID buyer = TenantContext.requireCompanyId();
        if (idempotencyKey != null) {
            Optional<OrderPayment> existing = orderPayments.findByBuyerCompanyIdAndIdempotencyKey(buyer, idempotencyKey);
            if (existing.isPresent()) {
                return new Created(existing.get(), true);
            }
        }
        OrderPayment op = tx.execute(s -> reserve(orderRef, amount, method, idempotencyKey, payerEmail, user, buyer));
        if (op == null || "transfer".equals(method)) {
            return new Created(op, false);
        }
        List<PaymentGateway.CheckoutLine> lines = payments.findByOrderPaymentId(op.getId()).stream()
                .map(p -> invoices.findById(p.getInvoiceId())
                        .map(inv -> new PaymentGateway.CheckoutLine(
                                (inv.getKind() == InvoiceKind.TRANSPORT ? "Transport — " : "Towary — ") + inv.getNumber(),
                                p.getAmount()))
                        .orElseThrow())
                .toList();
        PaymentGateway.CheckoutSession session;
        try {
            session = gateway.createCheckout(new PaymentGateway.CheckoutRequest(op.getId(), op.getOrderId(),
                    op.getOrderNumber(), method, payerEmail, lines, op.getExpiresAt()));
        } catch (DomainException e) {
            tx.executeWithoutResult(s -> orderPayments.findById(op.getId())
                    .ifPresent(fresh -> sessions.close(fresh, OrderPayment.FAILED, "GATEWAY_ERROR")));
            throw e;
        }
        OrderPayment saved = tx.execute(s -> {
            OrderPayment fresh = orderPayments.findById(op.getId()).orElseThrow();
            fresh.setStripeSessionId(session.sessionId());
            fresh.setCheckoutUrl(session.url());
            if (session.paymentIntentId() != null) {
                fresh.setStripePaymentIntentId(session.paymentIntentId());
            }
            return fresh;
        });
        return new Created(saved, false);
    }

    private OrderPayment reserve(String orderRef, BigDecimal amount, String method, String idempotencyKey,
                                 String payerEmail, CurrentUser user, UUID buyer) {
        List<Invoice> orderInvoices = orderInvoicesForBuyer(orderRef, buyer);
        List<Invoice> open = orderInvoices.stream().filter(Invoice::acceptsPayments)
                .filter(i -> i.balance().signum() > 0)
                .sorted(Comparator.comparing((Invoice i) -> i.getKind() == InvoiceKind.TRANSPORT ? 0 : 1))
                .toList();
        if (open.isEmpty()) {
            throw BillingErrors.notPayable("Order " + orderRef + " has nothing to pay");
        }
        // Retry after an abandoned checkout tab: a card/P24 request for the WHOLE outstanding balance supersedes the
        // buyer's own PENDING sessions. A partial request keeps §4.4a (pending sessions hold their amount → 422).
        BigDecimal outstanding = open.stream().map(Invoice::balance).reduce(Amounts.ZERO, BigDecimal::add);
        if (!"transfer".equals(method) && amount.compareTo(outstanding) == 0) {
            sessions.supersedePending(open.getFirst().getOrderId(), buyer);
            orderPayments.flush();
        }
        Map<UUID, BigDecimal> reserved = reservedByInvoice(open);
        BigDecimal available = open.stream().map(i -> Amounts.max0(i.balance().subtract(reserved.getOrDefault(i.getId(), Amounts.ZERO))))
                .reduce(Amounts.ZERO, BigDecimal::add);
        if (amount.signum() <= 0 || amount.compareTo(available) > 0) {
            throw BillingErrors.exceedsBalance(available);
        }
        Instant now = clock.instant();
        Invoice goods = open.stream().filter(i -> i.getKind() == InvoiceKind.GOODS).findFirst().orElse(open.getFirst());
        OrderPayment op = new OrderPayment();
        op.setId(UUID.randomUUID());
        op.setOrderId(goods.getOrderId());
        op.setOrderNumber(goods.getOrderNumber());
        op.setBuyerCompanyId(buyer);
        op.setSellerName(goods.getSellerName());
        op.setAmount(amount);
        op.setMethod(method);
        op.setStatus(OrderPayment.PENDING);
        op.setPartial(amount.compareTo(available) < 0);
        op.setPayerEmail(payerEmail == null ? "" : payerEmail);
        op.setGateway("transfer".equals(method) ? "none" : gateway.name());
        op.setIdempotencyKey(idempotencyKey);
        op.setCreatedBy(user.userId());
        op.setCreatedAt(now);
        op.setExpiresAt("transfer".equals(method) ? null : now.plus(props.payments().sessionTtl()));
        orderPayments.save(op);

        BigDecimal left = amount;
        for (Invoice inv : open) {
            if (left.signum() <= 0) {
                break;
            }
            BigDecimal room = Amounts.max0(inv.balance().subtract(reserved.getOrDefault(inv.getId(), Amounts.ZERO)));
            BigDecimal part = room.min(left);
            if (part.signum() <= 0) {
                continue;
            }
            left = left.subtract(part);
            Payment p = new Payment();
            p.setId(UUID.randomUUID());
            p.setInvoiceId(inv.getId());
            p.setOrderPaymentId(op.getId());
            p.setMethod("transfer".equals(method) ? Payment.Method.BANK_TRANSFER : Payment.Method.STRIPE);
            p.setChannel(method);
            p.setAmount(part);
            p.setStatus(Payment.Status.PENDING);
            p.setCreatedAt(now);
            payments.save(p);
        }
        return op;
    }

    /** Σ of PENDING/PROCESSING card payments per invoice — they hold their amount until the session ends (§4.4a). */
    private Map<UUID, BigDecimal> reservedByInvoice(List<Invoice> open) {
        return payments.findByInvoiceIdIn(open.stream().map(Invoice::getId).toList()).stream()
                .filter(p -> p.getStatus().open() && p.getMethod() == Payment.Method.STRIPE)
                .collect(Collectors.toMap(Payment::getInvoiceId, Payment::getAmount, BigDecimal::add));
    }

    private List<Invoice> orderInvoicesForBuyer(String orderRef, UUID buyer) {
        List<Invoice> found;
        try {
            found = invoices.lockByOrderId(UUID.fromString(orderRef));
        } catch (IllegalArgumentException e) {
            List<Invoice> byNumber = invoices.findByOrderNumber(orderRef);
            found = byNumber.isEmpty() ? byNumber : invoices.lockByOrderId(byNumber.getFirst().getOrderId());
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

    @Transactional(readOnly = true)
    public OrderPayment get(UUID paymentId) {
        UUID company = TenantContext.requireCompanyId();
        return orderPayments.findById(paymentId)
                .filter(p -> company.equals(p.getBuyerCompanyId()))
                .orElseThrow(() -> new NotFoundException("Payment " + paymentId));
    }

    @Transactional(readOnly = true)
    public String invoiceNumberOf(OrderPayment op) {
        List<Payment> parts = payments.findByOrderPaymentId(op.getId());
        List<Invoice> inv = invoices.findAllById(parts.stream().map(Payment::getInvoiceId).toList());
        return inv.stream().sorted(Comparator.comparing((Invoice i) -> i.getKind() == InvoiceKind.GOODS ? 0 : 1))
                .map(Invoice::getNumber).findFirst()
                .orElseGet(() -> invoices.findByOrderIdAndKind(op.getOrderId(), InvoiceKind.GOODS).map(Invoice::getNumber).orElse(""));
    }

    // ------------------------------------------------------------------------- gateway outcomes

    /** Fake gateway only (local profile): the simulated checkout page reports the outcome. */
    @Transactional
    public OrderPayment simulate(UUID paymentId, String outcome, String cardLast4) {
        if (!gateway.supportsSimulation()) {
            throw new DomainException(BillingErrors.SIMULATION_DISABLED, HttpStatus.NOT_FOUND,
                    "Payment simulation is only available with the fake gateway");
        }
        OrderPayment op = get(paymentId);
        switch (outcome) {
            case "success" -> succeeded(op, op.getStripePaymentIntentId(), cardLast4 == null ? "4242" : cardLast4);
            case "failed" -> failed(op, "CARD_DECLINED", OrderPayment.FAILED);
            default -> failed(op, "CANCELLED", OrderPayment.CANCELLED);
        }
        return op;
    }

    /**
     * Money arrived for an order payment. Idempotent; never SUCCEEDED → FAILED. Allocations on invoices that no
     * longer accept money (cancelled/corrected/paid meanwhile) are refunded at once and publish no PaymentReceived.
     */
    @Transactional
    public void succeeded(OrderPayment op, String paymentIntentId, String cardLast4) {
        if (OrderPayment.SUCCEEDED.equals(op.getStatus())) {
            return;
        }
        Instant now = clock.instant();
        op.setStatus(OrderPayment.SUCCEEDED);
        op.setCompletedAt(now);
        op.setFailureCode(null);
        if (paymentIntentId != null) op.setStripePaymentIntentId(paymentIntentId);
        if (cardLast4 != null) op.setCardLast4(cardLast4);
        List<Invoice> locked = invoices.lockByOrderId(op.getOrderId());
        Map<UUID, Invoice> byId = locked.stream().collect(Collectors.toMap(Invoice::getId, Function.identity()));
        boolean anyPaid = false;
        for (Payment p : payments.findByOrderPaymentId(op.getId())) {
            if (p.getStatus().settled()) {
                continue;
            }
            p.setStripePaymentIntentId(op.getStripePaymentIntentId());
            Invoice inv = byId.get(p.getInvoiceId());
            BigDecimal room = inv.acceptsPayments() ? inv.balance() : Amounts.ZERO;
            if (room.compareTo(p.getAmount()) >= 0) {
                anyPaid |= settlement.settle(inv, p, now);
                continue;
            }
            // late payment / overpayment: book what fits, refund the rest immediately
            BigDecimal excess = p.getAmount().subtract(room);
            if (room.signum() > 0) {
                Payment fitting = splitOff(p, room);
                anyPaid |= settlement.settle(inv, fitting, now);
            }
            p.setStatus(Payment.Status.SUCCEEDED);
            p.setBookedAt(now);
            p.setAmount(excess);
            refunds.refundLatePayment(inv, p, excess);
        }
        if (anyPaid) {
            settlement.completeOrderIfPaid(op.getOrderId());
        }
    }

    private Payment splitOff(Payment source, BigDecimal amount) {
        Payment part = new Payment();
        part.setId(UUID.randomUUID());
        part.setInvoiceId(source.getInvoiceId());
        part.setOrderPaymentId(source.getOrderPaymentId());
        part.setMethod(source.getMethod());
        part.setChannel(source.getChannel());
        part.setAmount(amount);
        part.setStatus(Payment.Status.PENDING);
        part.setStripePaymentIntentId(source.getStripePaymentIntentId());
        part.setCreatedAt(source.getCreatedAt());
        return payments.save(part);
    }

    @Transactional
    public void processing(OrderPayment op, String paymentIntentId) {
        if (!OrderPayment.PENDING.equals(op.getStatus())) {
            return;
        }
        op.setStatus(OrderPayment.PROCESSING);
        if (paymentIntentId != null) op.setStripePaymentIntentId(paymentIntentId);
        payments.findByOrderPaymentId(op.getId()).stream().filter(p -> p.getStatus() == Payment.Status.PENDING)
                .forEach(p -> p.setStatus(Payment.Status.PROCESSING));
    }

    /** Declined / expired / cancelled; ignored for a payment that already succeeded. */
    @Transactional
    public void failed(OrderPayment op, String failureCode, String status) {
        if (!op.isOpen()) {
            return;
        }
        sessions.close(op, status, failureCode);
        UUID invoiceId = payments.findByOrderPaymentId(op.getId()).stream().map(Payment::getInvoiceId).findFirst().orElse(null);
        events.paymentFailed(op.getOrderId(), op.getOrderNumber(), op.getBuyerCompanyId(), invoiceId, op.getId(),
                failureCode);
    }

    /** Expiry job: open sessions past {@code expires_at} (30 min) → CANCELLED + PaymentFailed{EXPIRED}. */
    @Transactional
    public int expireStale() {
        int n = 0;
        for (OrderPayment op : orderPayments.findExpired(clock.instant())) {
            if (op.getStripeSessionId() != null && gateway.name().equals(op.getGateway())) {
                gateway.expireCheckout(op.getStripeSessionId());
            }
            failed(op, "EXPIRED", OrderPayment.CANCELLED);
            n++;
        }
        return n;
    }

    // ------------------------------------------------------------------------- bank transfer

    /**
     * DLG-214 "Zarejestruj przelew": registered by the side receiving the money (GOODS: seller's SALES_MANAGER /
     * COMPANY_FINANCE / COMPANY_ADMIN; TRANSPORT / COMMISSION: platform FINANCE_OFFICER / moderator); the buyer
     * gets 403 (T-BIL-07). Duplicate bank reference on the same invoice returns the existing payment.
     */
    @Transactional
    public Payment registerTransfer(String invoiceRef, BigDecimal amount, String bookedAt, String reference) {
        CurrentUser user = TenantContext.require();
        Invoice inv = lookup.require(invoiceRef);
        boolean issuerSide = inv.getIssuerCompanyId().equals(user.companyId());
        Set<String> allowed = inv.getKind() == InvoiceKind.GOODS ? SELLER_FINANCE_ROLES : PLATFORM_FINANCE_ROLES;
        boolean platformOfficer = !inv.getKind().equals(InvoiceKind.GOODS) && InvoiceLookup.isPlatformFinance(user);
        if (!((issuerSide && user.roles().stream().anyMatch(allowed::contains)) || platformOfficer)) {
            throw new ForbiddenException(ErrorCodes.FORBIDDEN_ROLE, "Only the receiving side registers a bank transfer");
        }
        Optional<Payment> duplicate = payments.findByInvoiceIdAndBankReference(inv.getId(), reference.trim());
        if (duplicate.isPresent()) {
            if (duplicate.get().getAmount().compareTo(amount) == 0) {
                return duplicate.get();
            }
            throw new ConflictException(BillingErrors.PAYMENT_DUPLICATE_REFERENCE, reference);
        }
        return bookTransfer(invoices.lockByOrderId(inv.getOrderId()).stream().filter(i -> i.getId().equals(inv.getId()))
                .findFirst().orElse(inv), amount, parseBookedAt(bookedAt), reference.trim(), user.userId());
    }

    /** Books a bank transfer on an invoice (also used by platform reconciliation). */
    @Transactional
    public Payment bookTransfer(Invoice inv, BigDecimal amount, Instant bookedAt, String reference, UUID registeredBy) {
        if (!inv.acceptsPayments()) {
            throw BillingErrors.notPayable("Invoice " + inv.getNumber() + " is " + inv.getStatus());
        }
        if (amount.signum() <= 0 || amount.compareTo(inv.balance()) > 0) {
            throw BillingErrors.exceedsBalance(inv.balance());
        }
        Payment p = new Payment();
        p.setId(UUID.randomUUID());
        p.setInvoiceId(inv.getId());
        p.setMethod(Payment.Method.BANK_TRANSFER);
        p.setChannel("transfer");
        p.setAmount(Amounts.scale(amount));
        p.setStatus(Payment.Status.PENDING);
        p.setBankReference(reference);
        p.setRegisteredBy(registeredBy);
        p.setCreatedAt(clock.instant());
        payments.save(p);
        if (settlement.settle(inv, p, bookedAt)) {
            settlement.completeOrderIfPaid(inv.getOrderId());
        }
        return p;
    }

    private Instant parseBookedAt(String raw) {
        try {
            if (raw.length() <= 10) {
                return LocalDate.parse(raw).atTime(12, 0).atZone(NexlifyTime.ZONE).toInstant();
            }
            return raw.endsWith("Z") ? Instant.parse(raw) : OffsetDateTime.parse(raw).toInstant();
        } catch (DateTimeParseException e) {
            throw new ValidationException(ErrorCodes.VALIDATION_FAILED, "bookedAt must be an ISO date or date-time");
        }
    }

    // ------------------------------------------------------------------------- lookups for webhooks

    @Transactional
    public Optional<OrderPayment> findForGateway(String paymentId, String sessionId, String paymentIntentId) {
        Optional<OrderPayment> op = Optional.empty();
        if (paymentId != null) {
            try {
                op = orderPayments.findById(UUID.fromString(paymentId));
            } catch (IllegalArgumentException ignored) {
                // not ours
            }
        }
        if (op.isEmpty() && sessionId != null) op = orderPayments.findFirstByStripeSessionId(sessionId);
        if (op.isEmpty() && paymentIntentId != null) op = orderPayments.findFirstByStripePaymentIntentId(paymentIntentId);
        return op;
    }

    List<Payment> partsOf(OrderPayment op) {
        return new ArrayList<>(payments.findByOrderPaymentId(op.getId()));
    }
}
