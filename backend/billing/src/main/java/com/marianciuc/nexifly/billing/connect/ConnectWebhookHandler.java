package com.marianciuc.nexifly.billing.connect;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.payment.WebhookEventHandler;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Stripe events of connected accounts: {@code account.updated} (onboarding state) and {@code payout.*} (bank payouts). */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConnectWebhookHandler implements WebhookEventHandler {

    private static final Set<String> PAYOUT_EVENTS = Set.of("payout.created", "payout.updated", "payout.paid",
            "payout.failed", "payout.canceled");

    private final ConnectService connectService;
    private final SellerAccountRepository accounts;
    private final SellerPayoutRepository payouts;
    private final Clock clock;

    @Override
    public boolean handles(String eventType, JsonNode event) {
        return "account.updated".equals(eventType) || PAYOUT_EVENTS.contains(eventType);
    }

    @Override
    public void handle(String eventType, JsonNode event) {
        JsonNode obj = event.path("data").path("object");
        if ("account.updated".equals(eventType)) {
            String id = text(obj, "id");
            if (id == null) {
                return;
            }
            List<String> due = new ArrayList<>();
            obj.path("requirements").path("currently_due").forEach(n -> due.add(n.asString()));
            connectService.onAccountUpdated(id, obj.path("details_submitted").asBoolean(false),
                    obj.path("charges_enabled").asBoolean(false), obj.path("payouts_enabled").asBoolean(false),
                    "active".equals(text(obj.path("capabilities"), "transfers")), due,
                    text(obj.path("requirements"), "disabled_reason"));
            return;
        }
        String accountId = text(event, "account");
        String payoutId = text(obj, "id");
        if (accountId == null || payoutId == null) {
            return;
        }
        accounts.findByAccountId(accountId).ifPresentOrElse(account -> {
            SellerPayout p = payouts.findById(payoutId).orElseGet(() -> {
                SellerPayout fresh = new SellerPayout();
                fresh.setProviderPayoutId(payoutId);
                fresh.setCreatedAt(clock.instant());
                return fresh;
            });
            p.setCompanyId(account.getCompanyId());
            p.setAccountId(accountId);
            p.setAmount(obj.path("amount").isNumber() ? Amounts.fromMinor(obj.path("amount").asLong()) : BigDecimal.ZERO);
            p.setCurrency(text(obj, "currency") == null ? "PLN" : text(obj, "currency").toUpperCase());
            p.setStatus(text(obj, "status") == null ? eventType.substring("payout.".length()) : text(obj, "status"));
            if (obj.path("arrival_date").isNumber()) {
                p.setArrivalDate(LocalDate.ofEpochDay(obj.path("arrival_date").asLong() / 86400));
            }
            p.setUpdatedAt(clock.instant());
            payouts.save(p);
        }, () -> log.info("{} for unknown account {} ignored", eventType, accountId));
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n == null ? null : n.get(field);
        return v == null || v.isNull() || v.isObject() ? null : v.asString();
    }
}
