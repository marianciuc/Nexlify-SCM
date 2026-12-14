package com.marianciuc.nexifly.billing;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.config.BillingProperties;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceStatus;
import com.marianciuc.nexifly.billing.payment.Payment;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** Shared builders for the Mockito unit tests: default {@code billing.*} properties, entities, a fixed clock, a caller. */
public final class BillingFixtures {

    /** Wednesday 2026-03-18 11:00 Europe/Warsaw. */
    public static final Instant NOW = Instant.parse("2026-03-18T10:00:00Z");
    public static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    public static final UUID PLATFORM = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private BillingFixtures() {
    }

    /** The {@code @DefaultValue}s of {@link BillingProperties}. */
    public static BillingProperties props() {
        return props(new BillingProperties.Payments("auto", false, "", "", Duration.ofSeconds(300),
                "http://localhost:5173/buyer/payments/return", "http://localhost:5173/buyer/payments/return",
                "http://localhost:5173/buyer/payments/stripe", Duration.ofMinutes(30), "", "http://localhost:5173/company/subscription"));
    }

    public static BillingProperties props(BillingProperties.Payments payments) {
        return new BillingProperties(
                new BillingProperties.Platform(PLATFORM, new BigDecimal("23")),
                new BillingProperties.Commission(new BigDecimal("3.00"), new BigDecimal("2.00"), new BigDecimal("5.00"),
                        new BigDecimal("1.00"), new BigDecimal("23"), 14),
                payments,
                new BillingProperties.Users("http://localhost:8081"),
                new BillingProperties.Finance(List.of(new BigDecimal("4.5"), new BigDecimal("5.0"))));
    }

    public static Invoice invoice(InvoiceKind kind, InvoiceStatus status, String net, String gross, String paid,
                                  Instant issuedAt) {
        Invoice i = new Invoice();
        i.setId(UUID.randomUUID());
        i.setNumber("FV/" + kind + "/" + i.getId().toString().substring(0, 4));
        i.setKind(kind);
        i.setStatus(status);
        i.setNet(Amounts.scale(new BigDecimal(net)));
        i.setGross(Amounts.scale(new BigDecimal(gross)));
        i.setVat(Amounts.scale(new BigDecimal(gross).subtract(new BigDecimal(net))));
        i.setPaid(Amounts.scale(new BigDecimal(paid)));
        i.setIssuedAt(issuedAt);
        return i;
    }

    public static Payment payment(UUID invoiceId, Payment.Method method, Payment.Status status, String amount,
                                  Instant bookedAt) {
        Payment p = new Payment();
        p.setId(UUID.randomUUID());
        p.setInvoiceId(invoiceId);
        p.setMethod(method);
        p.setChannel(method == Payment.Method.STRIPE ? "card" : "transfer");
        p.setStatus(status);
        p.setAmount(Amounts.scale(new BigDecimal(amount)));
        p.setCreatedAt(bookedAt);
        p.setBookedAt(bookedAt);
        return p;
    }

    public static CurrentUser user(UUID companyId, String... roles) {
        return new CurrentUser(UUID.randomUUID(), companyId, Set.of(roles), Set.of());
    }

    /** Puts {@code user} into the SecurityContext so {@code TenantContext} sees it; undo with {@link #logout()}. */
    public static CurrentUser login(CurrentUser user) {
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(user, null, List.of()));
        return user;
    }

    public static void logout() {
        SecurityContextHolder.clearContext();
    }

    public static BigDecimal money(String value) {
        return Amounts.scale(new BigDecimal(value));
    }
}
