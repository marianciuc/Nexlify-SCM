package com.marianciuc.nexifly.billing.connect;

import java.time.Clock;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.finance.SellerFinanceService;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.payment.Payment;
import com.marianciuc.nexifly.billing.payment.PaymentRepository;
import com.marianciuc.nexifly.billing.web.dto.FinanceDtos;
import com.marianciuc.nexifly.commons.context.TenantContext;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;

/**
 * Seller finance with real money flows (WS-8): the payouts list shows the provider transfers, financing payouts and bank
 * payouts of the seller ({@link SellerPayoutSource}); the weekly forecast of {@link SellerFinanceService} stays only for
 * provider (STRIPE) payments that have no transfer row, and bank-transfer payments are no payout at all (they reach the
 * seller directly). A subclass because the finance package sits in a package cycle that must not gain dependencies.
 */
@Service
@Primary
public class ConnectAwareSellerFinance extends SellerFinanceService {

    private final List<SellerPayoutSource> sources;

    public ConnectAwareSellerFinance(InvoiceRepository invoices, PaymentRepository payments, Clock clock,
                                     List<SellerPayoutSource> sources) {
        super(invoices, payments, clock);
        this.sources = sources;
    }

    @Override
    protected List<FinanceDtos.SellerPayout> payouts(List<Payment> received, Map<UUID, Invoice> byId, ZonedDateTime now) {
        UUID seller = TenantContext.requireCompanyId();
        List<FinanceDtos.SellerPayout> out = new ArrayList<>();
        Set<UUID> covered = new HashSet<>();
        for (SellerPayoutSource source : sources) {
            covered.addAll(source.coveredPayments(seller));
            for (SellerPayoutSource.PayoutRow r : source.payoutsOf(seller)) {
                out.add(new FinanceDtos.SellerPayout(r.id(), r.date().toString(), Amounts.str(r.amount()), r.status(),
                        "FINANCING".equals(r.source()) || "STRIPE_TRANSFER".equals(r.source()) ? 1 : 0, r.source(),
                        r.orderNumber(), r.reference()));
            }
        }
        out.addAll(super.payouts(received.stream().filter(p -> p.getMethod() == Payment.Method.STRIPE)
                .filter(p -> !covered.contains(p.getId())).toList(), byId, now));
        out.sort(Comparator.comparing(FinanceDtos.SellerPayout::date).reversed());
        return out;
    }
}
