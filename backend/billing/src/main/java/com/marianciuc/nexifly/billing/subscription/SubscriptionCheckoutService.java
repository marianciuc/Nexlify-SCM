package com.marianciuc.nexifly.billing.subscription;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.common.BillingErrors;
import com.marianciuc.nexifly.billing.config.BillingProperties;
import com.marianciuc.nexifly.billing.payment.gateway.PaymentGateway;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Paying for a WS-0 plan (WS-8). A checkout is created for a validated plan change; the plan is activated in users only
 * when the provider confirms the payment (webhook / simulated outcome), never on the buyer's redirect. Renewals keep it
 * ACTIVE ({@code invoice.paid}); a failed renewal marks PAST_DUE; a final cancellation asks users for a normal downgrade.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SubscriptionCheckoutService {

    private final SubscriptionCheckoutRepository checkouts;
    private final PaymentGateway gateway;
    private final UsersSubscriptionClient users;
    private final BillingProperties props;
    private final Clock clock;
    private final PlatformTransactionManager txManager;

    /** Called by users (system identity) for a plan change it already validated. */
    public SubscriptionViews.CheckoutView create(SubscriptionViews.CreateCheckout request) {
        BigDecimal amount = Amounts.parse(request.amountPln(), "amountPln");
        if (amount.signum() <= 0) {
            throw new ConflictException(BillingErrors.SUBSCRIPTION_CHECKOUT_CLOSED, "A free plan needs no payment");
        }
        TransactionTemplate tx = new TransactionTemplate(txManager);
        Instant now = clock.instant();
        SubscriptionCheckout c = new SubscriptionCheckout();
        c.setId(UUID.randomUUID());
        c.setCompanyId(request.companyId());
        c.setPlan(request.plan());
        c.setModules(String.join(",", request.modules() == null ? List.of() : request.modules()));
        c.setAmount(amount);
        c.setGateway(gateway.name());
        c.setPayerEmail(request.payerEmail() == null ? "" : request.payerEmail());
        c.setCreatedBy(request.createdBy());
        c.setCreatedAt(now);
        c.setExpiresAt(now.plus(props.payments().sessionTtl()));
        tx.executeWithoutResult(s -> {
            // one open checkout per company: a new one supersedes (and the provider session of the old one just expires)
            checkouts.findFirstByCompanyIdOrderByCreatedAtDesc(c.getCompanyId()).filter(SubscriptionCheckout::open)
                    .ifPresent(old -> old.setStatus(SubscriptionCheckout.EXPIRED));
            checkouts.save(c);
        });
        PaymentGateway.SubscriptionSession session;
        try {
            session = gateway.createSubscriptionCheckout(new PaymentGateway.SubscriptionRequest(c.getId(), c.getCompanyId(),
                    request.planName(), amount, c.getPayerEmail(), c.getExpiresAt(), props.payments().subscriptionReturnUrl()));
        } catch (DomainException e) {
            tx.executeWithoutResult(s -> checkouts.findById(c.getId()).ifPresent(fresh -> {
                fresh.setStatus(SubscriptionCheckout.FAILED);
                fresh.setFailureCode("GATEWAY_ERROR");
            }));
            throw e;
        }
        SubscriptionCheckout saved = tx.execute(s -> {
            SubscriptionCheckout fresh = checkouts.findById(c.getId()).orElseThrow();
            fresh.setSessionId(session.sessionId());
            fresh.setCheckoutUrl(session.url());
            return fresh;
        });
        return view(saved);
    }

    @Transactional(readOnly = true)
    public SubscriptionViews.CheckoutView get(UUID id) {
        return view(own(id));
    }

    /** The company's latest checkout (the subscription screen shows PAST_DUE / pending state), or null. */
    @Transactional(readOnly = true)
    public SubscriptionViews.CheckoutView latest() {
        return checkouts.findFirstByCompanyIdOrderByCreatedAtDesc(TenantContext.requireCompanyId()).map(this::view).orElse(null);
    }

    /** Fake gateway only: the stand's payment page reports the outcome, like the provider's webhook would. */
    public SubscriptionViews.CheckoutView simulate(UUID id, String outcome) {
        if (!gateway.supportsSimulation()) {
            throw new DomainException(BillingErrors.SIMULATION_DISABLED, HttpStatus.NOT_FOUND,
                    "Payment simulation is only available with the fake gateway");
        }
        TransactionTemplate tx = new TransactionTemplate(txManager);
        SubscriptionCheckout c = tx.execute(s -> own(id));
        if ("success".equals(outcome)) {
            tx.executeWithoutResult(s -> markPaid(c.getId(), "sub_fake_" + c.getId().toString().replace("-", ""),
                    clock.instant().plusSeconds(30L * 86400)));
        } else {
            tx.executeWithoutResult(s -> close(c.getId(),
                    "failed".equals(outcome) ? SubscriptionCheckout.FAILED : SubscriptionCheckout.EXPIRED,
                    "failed".equals(outcome) ? "CARD_DECLINED" : "CANCELLED"));
        }
        return tx.execute(s -> view(own(id)));
    }

    // ------------------------------------------------------------------------- provider outcomes

    /**
     * Payment confirmed: users activates the plan first, then the checkout turns ACTIVE. Idempotent (an ACTIVE checkout only
     * refreshes its period); a failing users call propagates so that the webhook is retried.
     */
    @Transactional
    public void markPaid(UUID checkoutId, String providerSubscriptionId, Instant periodEnd) {
        SubscriptionCheckout c = checkouts.findById(checkoutId).orElse(null);
        if (c == null) {
            log.info("paid subscription checkout {} is unknown, ignored", checkoutId);
            return;
        }
        if (SubscriptionCheckout.ACTIVE.equals(c.getStatus())) {
            if (periodEnd != null) {
                c.setPeriodEnd(periodEnd);
            }
            return;
        }
        if (!c.open() && !SubscriptionCheckout.PAST_DUE.equals(c.getStatus())) {
            // a late confirmation of an expired/failed session still paid for the plan: activate it
            log.info("subscription checkout {} confirmed in status {}", c.getId(), c.getStatus());
        }
        users.activate(new UsersSubscriptionClient.Activation(c.getCompanyId(), c.getPlan(), modulesOf(c), c.getId().toString()));
        c.setStatus(SubscriptionCheckout.ACTIVE);
        c.setFailureCode(null);
        c.setActivatedAt(clock.instant());
        c.setProviderSubscriptionId(providerSubscriptionId != null ? providerSubscriptionId : c.getProviderSubscriptionId());
        c.setPeriodEnd(periodEnd);
    }

    @Transactional
    public void close(UUID checkoutId, String status, String failureCode) {
        checkouts.findById(checkoutId).filter(SubscriptionCheckout::open).ifPresent(c -> {
            c.setStatus(status);
            c.setFailureCode(failureCode);
        });
    }

    @Transactional
    public void renewed(String providerSubscriptionId, Instant periodEnd) {
        checkouts.findFirstByProviderSubscriptionId(providerSubscriptionId).ifPresent(c -> {
            if (SubscriptionCheckout.PAST_DUE.equals(c.getStatus())) {
                c.setStatus(SubscriptionCheckout.ACTIVE);
                c.setFailureCode(null);
            }
            if (periodEnd != null) {
                c.setPeriodEnd(periodEnd);
            }
        });
    }

    /** Failed renewal: the plan stays (the plan model has no automatic downgrade), the company sees PAST_DUE. */
    @Transactional
    public void renewalFailed(String providerSubscriptionId, String code) {
        checkouts.findFirstByProviderSubscriptionId(providerSubscriptionId)
                .filter(c -> SubscriptionCheckout.ACTIVE.equals(c.getStatus()))
                .ifPresent(c -> {
                    c.setStatus(SubscriptionCheckout.PAST_DUE);
                    c.setFailureCode(code);
                });
    }

    /** Final cancellation at the provider: users tries a normal downgrade to START and may refuse it (limits). */
    @Transactional
    public void canceled(String providerSubscriptionId) {
        checkouts.findFirstByProviderSubscriptionId(providerSubscriptionId).ifPresent(c -> {
            c.setStatus(SubscriptionCheckout.CANCELED);
            UsersSubscriptionClient.Outcome out = users.cancel(c.getCompanyId(), c.getId().toString());
            c.setFailureCode(out.applied() ? null : out.reason());
        });
    }

    /** Expiry job: open checkouts past {@code expires_at}. */
    @Transactional
    public int expireStale() {
        List<SubscriptionCheckout> stale = checkouts.findByStatusAndExpiresAtBefore(SubscriptionCheckout.PENDING, clock.instant());
        stale.forEach(c -> c.setStatus(SubscriptionCheckout.EXPIRED));
        return stale.size();
    }

    // ------------------------------------------------------------------------- lookups for the webhook

    @Transactional(readOnly = true)
    public boolean knownSession(String sessionId) {
        return sessionId != null && checkouts.findFirstBySessionId(sessionId).isPresent();
    }

    @Transactional(readOnly = true)
    public boolean knownSubscription(String providerSubscriptionId) {
        return providerSubscriptionId != null && checkouts.findFirstByProviderSubscriptionId(providerSubscriptionId).isPresent();
    }

    private SubscriptionCheckout own(UUID id) {
        UUID company = TenantContext.requireCompanyId();
        return checkouts.findById(id).filter(c -> company.equals(c.getCompanyId()))
                .orElseThrow(() -> new NotFoundException(BillingErrors.SUBSCRIPTION_CHECKOUT_NOT_FOUND, "Subscription checkout " + id));
    }

    private static List<String> modulesOf(SubscriptionCheckout c) {
        return c.getModules() == null || c.getModules().isBlank() ? List.of() : Arrays.asList(c.getModules().split(","));
    }

    private SubscriptionViews.CheckoutView view(SubscriptionCheckout c) {
        return new SubscriptionViews.CheckoutView(c.getId().toString(), c.getPlan(), modulesOf(c), Amounts.str(c.getAmount()),
                c.getStatus(), c.getCheckoutUrl(), gateway.supportsSimulation() && c.getGateway().equals(gateway.name()),
                c.getFailureCode(), c.getPeriodEnd() == null ? null : c.getPeriodEnd().toString(), c.getCreatedAt().toString());
    }
}
