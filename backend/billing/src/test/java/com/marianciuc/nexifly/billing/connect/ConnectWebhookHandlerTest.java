package com.marianciuc.nexifly.billing.connect;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static com.marianciuc.nexifly.billing.BillingFixtures.CLOCK;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ConnectWebhookHandlerTest {

    private final JsonMapper json = JsonMapper.builder().build();
    private final ConnectService connect = mock(ConnectService.class);
    private final SellerAccountRepository accounts = mock(SellerAccountRepository.class);
    private final SellerPayoutRepository payouts = mock(SellerPayoutRepository.class);
    private final ConnectWebhookHandler handler = new ConnectWebhookHandler(connect, accounts, payouts, CLOCK);
    private final UUID company = UUID.randomUUID();

    private JsonNode event(String s) {
        return json.readTree(s);
    }

    @Test
    void handlesOnlyAccountAndPayoutEvents() {
        JsonNode e = event("{}");
        assertThat(handler.handles("account.updated", e)).isTrue();
        assertThat(handler.handles("payout.paid", e)).isTrue();
        assertThat(handler.handles("charge.refunded", e)).isFalse();
    }

    @Test
    void accountUpdatedIsForwardedWithCapabilitiesAndRequirements() {
        handler.handle("account.updated", event("""
                {"data":{"object":{"id":"acct_1","details_submitted":true,"charges_enabled":true,"payouts_enabled":false,
                "capabilities":{"transfers":"active"},
                "requirements":{"currently_due":["external_account"],"disabled_reason":"requirements.past_due"}}}}"""));
        verify(connect).onAccountUpdated("acct_1", true, true, false, true, java.util.List.of("external_account"),
                "requirements.past_due");
        handler.handle("account.updated", event("{\"data\":{\"object\":{}}}"));
        verify(connect, org.mockito.Mockito.times(1)).onAccountUpdated(any(), org.mockito.ArgumentMatchers.anyBoolean(),
                org.mockito.ArgumentMatchers.anyBoolean(), org.mockito.ArgumentMatchers.anyBoolean(),
                org.mockito.ArgumentMatchers.anyBoolean(), any(), any());
    }

    @Test
    void payoutEventsCreateAndUpdateTheRowOfAKnownAccount() {
        SellerAccount a = new SellerAccount();
        a.setCompanyId(company);
        when(accounts.findByAccountId("acct_1")).thenReturn(Optional.of(a));
        when(payouts.findById("po_1")).thenReturn(Optional.empty());

        handler.handle("payout.created", event("""
                {"account":"acct_1","data":{"object":{"id":"po_1","amount":12345,"currency":"pln","status":"pending","arrival_date":86400}}}"""));

        ArgumentCaptor<SellerPayout> saved = ArgumentCaptor.forClass(SellerPayout.class);
        verify(payouts).save(saved.capture());
        assertThat(saved.getValue().getAmount()).isEqualByComparingTo("123.45");
        assertThat(saved.getValue().getCurrency()).isEqualTo("PLN");
        assertThat(saved.getValue().getStatus()).isEqualTo("pending");
        assertThat(saved.getValue().getArrivalDate()).hasToString("1970-01-02");
        assertThat(saved.getValue().getCompanyId()).isEqualTo(company);

        SellerPayout existing = new SellerPayout();
        when(payouts.findById("po_1")).thenReturn(Optional.of(existing));
        handler.handle("payout.paid", event("{\"account\":\"acct_1\",\"data\":{\"object\":{\"id\":\"po_1\"}}}"));
        assertThat(existing.getStatus()).isEqualTo("paid");
        assertThat(existing.getAmount()).isEqualByComparingTo("0");
    }

    @Test
    void payoutsOfUnknownAccountsOrWithoutIdsAreIgnored() {
        when(accounts.findByAccountId("acct_x")).thenReturn(Optional.empty());
        handler.handle("payout.paid", event("{\"account\":\"acct_x\",\"data\":{\"object\":{\"id\":\"po_1\"}}}"));
        handler.handle("payout.paid", event("{\"data\":{\"object\":{\"id\":\"po_1\"}}}"));
        handler.handle("payout.paid", event("{\"account\":\"acct_1\",\"data\":{\"object\":{}}}"));
        verify(payouts, never()).save(any());
    }
}
