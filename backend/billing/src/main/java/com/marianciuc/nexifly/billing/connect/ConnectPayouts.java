package com.marianciuc.nexifly.billing.connect;

import java.math.BigDecimal;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.billing.payment.SellerPayoutSource;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Real money flows of a seller for the finance screen: provider transfers, financing payouts and Stripe bank payouts. */
@Component
@RequiredArgsConstructor
public class ConnectPayouts implements SellerPayoutSource {

    private final SellerTransferRepository transfers;
    private final SellerPayoutRepository payouts;

    @Override
    @Transactional(readOnly = true)
    public List<PayoutRow> payoutsOf(UUID sellerCompanyId) {
        List<PayoutRow> rows = new ArrayList<>();
        for (SellerTransfer t : transfers.findBySellerCompanyIdOrderByCreatedAtDesc(sellerCompanyId)) {
            boolean financing = SellerTransfer.FINANCING.equals(t.getKind());
            String status = switch (t.getStatus()) {
                case SellerTransfer.PAID -> "PAID";
                case SellerTransfer.FAILED -> "FAILED";
                default -> "PLANNED";
            };
            BigDecimal amount = SellerTransfer.PENDING.equals(t.getStatus()) ? t.getAmount().subtract(t.getReversePending()) : t.net();
            rows.add(new PayoutRow(t.getId().toString(), t.getTransferredAt() != null ? t.getTransferredAt() : t.getCreatedAt(),
                    amount, status, financing ? "FINANCING" : "STRIPE_TRANSFER", t.getOrderNumber(),
                    t.getProviderTransferId() != null ? t.getProviderTransferId() : t.getFailureCode()));
        }
        for (SellerPayout p : payouts.findByCompanyIdOrderByCreatedAtDesc(sellerCompanyId)) {
            String status = switch (p.getStatus()) {
                case "paid" -> "PAID";
                case "failed", "canceled" -> "FAILED";
                default -> "PLANNED";
            };
            rows.add(new PayoutRow(p.getProviderPayoutId(), p.getArrivalDate() != null
                    ? p.getArrivalDate().atStartOfDay().toInstant(ZoneOffset.UTC) : p.getCreatedAt(), p.getAmount(), status,
                    "STRIPE_PAYOUT", null, p.getProviderPayoutId()));
        }
        rows.sort(Comparator.comparing(PayoutRow::date).reversed());
        return rows;
    }

    @Override
    @Transactional(readOnly = true)
    public Set<UUID> coveredPayments(UUID sellerCompanyId) {
        return transfers.findBySellerCompanyIdOrderByCreatedAtDesc(sellerCompanyId).stream()
                .map(SellerTransfer::getPaymentId).filter(java.util.Objects::nonNull).collect(Collectors.toSet());
    }
}
