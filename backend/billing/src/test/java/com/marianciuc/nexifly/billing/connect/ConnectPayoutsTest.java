package com.marianciuc.nexifly.billing.connect;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import static com.marianciuc.nexifly.billing.BillingFixtures.money;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ConnectPayoutsTest {

    private final SellerTransferRepository transfers = mock(SellerTransferRepository.class);
    private final SellerPayoutRepository payouts = mock(SellerPayoutRepository.class);
    private final ConnectPayouts source = new ConnectPayouts(transfers, payouts);
    private final UUID seller = UUID.randomUUID();

    private SellerTransfer transfer(String kind, String status, String amount, String at) {
        SellerTransfer t = new SellerTransfer();
        t.setId(UUID.randomUUID());
        t.setPaymentId(UUID.randomUUID());
        t.setKind(kind);
        t.setStatus(status);
        t.setAmount(money(amount));
        t.setOrderNumber("ZAM-1");
        t.setCreatedAt(Instant.parse(at));
        return t;
    }

    private SellerPayout payout(String id, String status, LocalDate arrival) {
        SellerPayout p = new SellerPayout();
        p.setProviderPayoutId(id);
        p.setStatus(status);
        p.setAmount(money("70"));
        p.setArrivalDate(arrival);
        p.setCreatedAt(Instant.parse("2026-03-05T10:00:00Z"));
        return p;
    }

    @Test
    void transfersFinancingAndBankPayoutsAreMergedNewestFirst() {
        SellerTransfer paid = transfer(SellerTransfer.TRANSFER, SellerTransfer.PAID, "100", "2026-03-10T10:00:00Z");
        paid.setReversedAmount(money("20"));
        paid.setTransferredAt(Instant.parse("2026-03-11T10:00:00Z"));
        paid.setProviderTransferId("tr_1");
        SellerTransfer waiting = transfer(SellerTransfer.TRANSFER, SellerTransfer.PENDING, "50", "2026-03-12T10:00:00Z");
        waiting.setReversePending(money("10"));
        waiting.setFailureCode("ACCOUNT_NOT_READY");
        SellerTransfer failed = transfer(SellerTransfer.TRANSFER, SellerTransfer.FAILED, "5", "2026-03-01T10:00:00Z");
        SellerTransfer financing = transfer(SellerTransfer.FINANCING, SellerTransfer.PAID, "900", "2026-03-09T10:00:00Z");
        when(transfers.findBySellerCompanyIdOrderByCreatedAtDesc(seller)).thenReturn(List.of(paid, waiting, failed, financing));
        when(payouts.findByCompanyIdOrderByCreatedAtDesc(seller)).thenReturn(List.of(
                payout("po_1", "paid", LocalDate.parse("2026-03-13")), payout("po_2", "in_transit", null),
                payout("po_3", "failed", null)));

        List<SellerPayoutSource.PayoutRow> rows = source.payoutsOf(seller);

        assertThat(rows).extracting(SellerPayoutSource.PayoutRow::source).containsExactly("STRIPE_PAYOUT", "STRIPE_TRANSFER",
                "STRIPE_TRANSFER", "FINANCING", "STRIPE_PAYOUT", "STRIPE_PAYOUT", "STRIPE_TRANSFER");
        SellerPayoutSource.PayoutRow w = rows.stream().filter(r -> r.reference() != null && r.reference().equals("ACCOUNT_NOT_READY")).findFirst().orElseThrow();
        assertThat(w.status()).isEqualTo("PLANNED");
        assertThat(w.amount()).isEqualByComparingTo("40.00");
        SellerPayoutSource.PayoutRow p = rows.stream().filter(r -> "tr_1".equals(r.reference())).findFirst().orElseThrow();
        assertThat(p.status()).isEqualTo("PAID");
        assertThat(p.amount()).isEqualByComparingTo("80.00");
        assertThat(rows).extracting(SellerPayoutSource.PayoutRow::status).contains("FAILED", "PLANNED", "PAID");
    }

    @Test
    void coveredPaymentsAreThePaymentsWithATransferRow() {
        SellerTransfer t = transfer(SellerTransfer.TRANSFER, SellerTransfer.PAID, "1", "2026-03-01T10:00:00Z");
        SellerTransfer noPayment = transfer(SellerTransfer.TRANSFER, SellerTransfer.PAID, "1", "2026-03-01T10:00:00Z");
        noPayment.setPaymentId(null);
        when(transfers.findBySellerCompanyIdOrderByCreatedAtDesc(seller)).thenReturn(List.of(t, noPayment));
        assertThat(source.coveredPayments(seller)).containsExactly(t.getPaymentId());
    }
}
