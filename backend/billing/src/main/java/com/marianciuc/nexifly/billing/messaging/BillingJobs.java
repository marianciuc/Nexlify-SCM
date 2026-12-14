package com.marianciuc.nexifly.billing.messaging;

import java.time.Clock;
import java.time.YearMonth;

import com.marianciuc.nexifly.billing.commission.CommissionService;
import com.marianciuc.nexifly.billing.invoice.InvoiceService;
import com.marianciuc.nexifly.billing.payment.PaymentService;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Scheduled jobs, one instance at a time (ShedLock, ADR-019), cron in Europe/Warsaw. */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "billing.jobs.enabled", havingValue = "true", matchIfMissing = true)
public class BillingJobs {

    private final InvoiceService invoices;
    private final CommissionService commissions;
    private final PaymentService payments;
    private final Clock clock;

    /** Daily 08:00: ISSUED / PARTIALLY_PAID past due → OVERDUE + InvoiceOverdue (vault 11 §4.5, T-BIL-09). */
    @Scheduled(cron = "${billing.jobs.overdue-cron:0 0 8 * * *}", zone = NexlifyTime.ZONE_ID)
    @SchedulerLock(name = "billing-overdue-invoices", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    public void overdueInvoices() {
        log.info("overdue job: {} invoice(s) became OVERDUE", invoices.markOverdue());
    }

    /** 1st of the month 02:00: COMMISSION invoices for the previous month (vault 35 §4, T-BIL-10). */
    @Scheduled(cron = "${billing.jobs.commission-cron:0 0 2 1 * *}", zone = NexlifyTime.ZONE_ID)
    @SchedulerLock(name = "billing-commission-invoices", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void commissionInvoices() {
        YearMonth previous = YearMonth.now(clock.withZone(NexlifyTime.ZONE)).minusMonths(1);
        log.info("commission job {}: {} invoice(s) issued", previous, commissions.invoicePeriod(previous));
    }

    /** Every minute: checkout sessions past their 30 min expiry → CANCELLED + PaymentFailed{EXPIRED}. */
    @Scheduled(fixedDelayString = "${billing.jobs.payment-expiry-delay:60s}", initialDelayString = "30s")
    @SchedulerLock(name = "billing-payment-expiry", lockAtMostFor = "PT5M")
    public void expirePayments() {
        int n = payments.expireStale();
        if (n > 0) {
            log.info("expired {} open checkout(s)", n);
        }
    }
}
