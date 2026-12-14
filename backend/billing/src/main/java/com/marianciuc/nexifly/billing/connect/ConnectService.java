package com.marianciuc.nexifly.billing.connect;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.common.BillingErrors;
import com.marianciuc.nexifly.billing.payment.gateway.PaymentGateway;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.DomainException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The caller's connected account (WS-8): create + onboarding link, on-demand refresh, simulated onboarding (fake gateway)
 * and the status written by {@code account.updated}. Everything is scoped to the JWT company: a company never sees or
 * touches another company's account.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConnectService {

    private final SellerAccountRepository accounts;
    private final SellerTransferRepository transfers;
    private final PaymentGateway gateway;
    private final TransferService transferService;
    private final ConnectProperties props;
    private final Clock clock;

    @Transactional(readOnly = true)
    public ConnectViews.AccountStatus status() {
        UUID company = TenantContext.requireCompanyId();
        return accounts.findById(company).map(this::view)
                .orElseGet(() -> ConnectViews.notCreated(gateway.name(), gateway.supportsSimulation()));
    }

    /** Creates the Express account on first use and returns a fresh onboarding URL (an Account Link is single-use). */
    @Transactional
    public ConnectViews.OnboardingLink onboarding() {
        UUID company = TenantContext.requireCompanyId();
        SellerAccount account = accounts.findById(company).orElse(null);
        if (account != null && !account.getGateway().equals(gateway.name())) {
            throw new DomainException(BillingErrors.CONNECT_ACCOUNT_GATEWAY_MISMATCH, HttpStatus.CONFLICT,
                    "The connected account was created with another payment provider");
        }
        if (account == null) {
            PaymentGateway.ConnectedAccount created = gateway.createConnectedAccount(company,
                    TenantContext.require().email(), "connect-account-" + company);
            account = new SellerAccount();
            account.setCompanyId(company);
            account.setGateway(gateway.name());
            account.setCreatedAt(clock.instant());
            apply(account, created);
        }
        accounts.save(account);
        return new ConnectViews.OnboardingLink(gateway.createAccountLink(account.getAccountId(), props.refreshUrl(), props.returnUrl()));
    }

    /** Reads the account at the provider (the buyer-facing page calls this after returning from onboarding). */
    @Transactional
    public ConnectViews.AccountStatus refresh() {
        UUID company = TenantContext.requireCompanyId();
        SellerAccount account = accounts.findById(company)
                .orElseThrow(() -> new DomainException(BillingErrors.CONNECT_ACCOUNT_NOT_FOUND, HttpStatus.NOT_FOUND,
                        "No connected account yet"));
        if (!gateway.supportsSimulation() && account.getGateway().equals(gateway.name())) {
            boolean wasReady = account.ready();
            apply(account, gateway.retrieveAccount(account.getAccountId()));
            accounts.save(account);
            if (!wasReady && account.ready()) {
                transferService.dispatchSeller(company);
            }
        }
        return view(account);
    }

    /** Fake gateway only: completes onboarding at once (the stand has no Stripe-hosted form). */
    @Transactional
    public ConnectViews.AccountStatus simulate() {
        if (!gateway.supportsSimulation()) {
            throw new DomainException(BillingErrors.SIMULATION_DISABLED, HttpStatus.NOT_FOUND,
                    "Onboarding simulation is only available with the fake gateway");
        }
        UUID company = TenantContext.requireCompanyId();
        SellerAccount account = accounts.findById(company).orElse(null);
        if (account == null) {
            onboarding();
            account = accounts.findById(company).orElseThrow();
        }
        apply(account, new PaymentGateway.ConnectedAccount(account.getAccountId(), true, true, true, true, List.of(), null));
        accounts.save(account);
        transferService.dispatchSeller(company);
        return view(account);
    }

    /** {@code account.updated}: the object of the event is the account; unknown accounts are ignored. */
    @Transactional
    public void onAccountUpdated(String accountId, boolean detailsSubmitted, boolean chargesEnabled, boolean payoutsEnabled,
                                 boolean transfersEnabled, List<String> requirementsDue, String disabledReason) {
        accounts.findByAccountId(accountId).ifPresentOrElse(account -> {
            boolean wasReady = account.ready();
            apply(account, new PaymentGateway.ConnectedAccount(accountId, detailsSubmitted, chargesEnabled, payoutsEnabled,
                    transfersEnabled, requirementsDue, disabledReason));
            accounts.save(account);
            if (!wasReady && account.ready()) {
                transferService.dispatchSeller(account.getCompanyId());
            }
        }, () -> log.info("account.updated for unknown account {} ignored", accountId));
    }

    private void apply(SellerAccount account, PaymentGateway.ConnectedAccount src) {
        account.setAccountId(src.accountId());
        account.setDetailsSubmitted(src.detailsSubmitted());
        account.setChargesEnabled(src.chargesEnabled());
        account.setPayoutsEnabled(src.payoutsEnabled());
        account.setTransfersEnabled(src.transfersEnabled());
        account.setRequirementsDue(String.join(",", src.requirementsDue() == null ? List.of() : src.requirementsDue()));
        account.setDisabledReason(src.disabledReason());
        account.setUpdatedAt(clock.instant());
    }

    private ConnectViews.AccountStatus view(SellerAccount a) {
        String status = a.isTransfersEnabled() && a.isPayoutsEnabled() ? "ACTIVE"
                : a.isDetailsSubmitted() ? "RESTRICTED" : "PENDING";
        List<SellerTransfer> waiting = transfers.findBySellerCompanyIdOrderByCreatedAtDesc(a.getCompanyId()).stream()
                .filter(t -> SellerTransfer.TRANSFER.equals(t.getKind()) && SellerTransfer.PENDING.equals(t.getStatus()))
                .toList();
        BigDecimal pending = waiting.stream().map(SellerTransfer::getAmount).reduce(Amounts.ZERO, BigDecimal::add);
        List<String> due = a.getRequirementsDue() == null || a.getRequirementsDue().isBlank() ? List.of()
                : Arrays.asList(a.getRequirementsDue().split(","));
        return new ConnectViews.AccountStatus(status, a.getGateway(), a.getAccountId(), a.isDetailsSubmitted(),
                a.isChargesEnabled(), a.isPayoutsEnabled(), a.isTransfersEnabled(), due, a.getDisabledReason(),
                gateway.supportsSimulation() && a.getGateway().equals(gateway.name()), waiting.size(), Amounts.str(pending));
    }
}
