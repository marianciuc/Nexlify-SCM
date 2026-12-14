package com.marianciuc.nexifly.analytics.service;

import com.marianciuc.nexifly.analytics.kpi.KpiMath;
import com.marianciuc.nexifly.analytics.kpi.SellerReliability;
import com.marianciuc.nexifly.analytics.query.FactsDao;
import com.marianciuc.nexifly.analytics.query.OrderRow;
import com.marianciuc.nexifly.analytics.web.Dto;
import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Buyer credit risk R_b and seller reliability S_s (note 36 §2-3, WP-30). Recomputed nightly (03:00) and lazily
 * when no scores exist; a tier change publishes {@code CompanyRiskScored} and crossing the 60/40 thresholds
 * publishes {@code SellerReliabilityScored} to {@code analytics-events} through the outbox.
 *
 * <p>An unchanged tier is still republished once its last publication is older than the heartbeat interval
 * (note 36 §6 "раз в сутки (heartbeat для R8)"): orders treats a {@code company_risk} row older than 48 h as tier C,
 * so a quiet buyer must be re-confirmed daily. The default 20 h makes every nightly run a heartbeat while restarts
 * and lazy recomputes during the day do not duplicate it; at most one event per buyer per interval keeps the
 * outbox (relayed in batches) from flooding.
 */
@Slf4j
@Service
public class RiskScoreService {

    public static final String TOPIC = "analytics-events";
    private static final long LOCK_KEY = 0x616e616c79746963L; // "analytic"

    private final FactsDao facts;
    private final OutboxWriter outbox;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final boolean recomputeOnStartup;
    private final TransactionTemplate tx;
    private final Duration riskHeartbeat;

    public RiskScoreService(FactsDao facts, OutboxWriter outbox, JdbcTemplate jdbc, Clock clock,
                            @Value("${nexlify.analytics.recompute-on-startup:true}") boolean recomputeOnStartup,
                            PlatformTransactionManager txManager,
                            @Value("${nexlify.analytics.risk-heartbeat:PT20H}") Duration riskHeartbeat) {
        this.tx = new TransactionTemplate(txManager);
        this.riskHeartbeat = riskHeartbeat;
        this.facts = facts;
        this.outbox = outbox;
        this.jdbc = jdbc;
        this.clock = clock;
        this.recomputeOnStartup = recomputeOnStartup;
    }

    @Scheduled(cron = "${nexlify.analytics.risk-job-cron:0 0 3 * * *}", zone = "Europe/Warsaw")
    @SchedulerLock(name = "analytics-risk-scores", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void nightly() {
        try {
            // self-invocation bypasses the @Transactional proxy: open the transaction explicitly
            tx.executeWithoutResult(status -> recompute());
        } catch (RuntimeException e) {
            log.error("Risk score recomputation failed", e);
        }
    }

    /** Fresh scores after a restart or a projection reset (cheap: one pass over 90 days of facts). */
    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        if (recomputeOnStartup) {
            nightly();
        }
    }

    /** @return number of companies scored (0 when another instance holds the lock) */
    @Transactional
    public int recompute() {
        Boolean locked = jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(?)", Boolean.class, LOCK_KEY);
        if (!Boolean.TRUE.equals(locked)) {
            return 0;
        }
        Instant now = clock.instant();
        Map<UUID, FactsDao.ScoreRow> previous = facts.riskScores();
        Map<UUID, FactsDao.Company> companies = companies();
        List<OrderRow> window = facts.ordersSubmitted(now.minus(Duration.ofDays(90)), now);
        Map<UUID, List<OrderRow>> asBuyer = window.stream().filter(o -> o.buyerId() != null)
                .collect(Collectors.groupingBy(OrderRow::buyerId));
        Map<UUID, List<OrderRow>> asSeller = window.stream().filter(o -> o.sellerId() != null)
                .collect(Collectors.groupingBy(OrderRow::sellerId));
        int scored = 0;
        for (FactsDao.Company c : companies.values()) {
            boolean buyer = c.has("BUY") || asBuyer.containsKey(c.id());
            boolean seller = c.has("SELL") || asSeller.containsKey(c.id());
            if (!buyer && !seller) {
                continue;
            }
            KpiMath.BuyerRisk risk = buyer ? buyerRisk(c, asBuyer.getOrDefault(c.id(), List.of()), now) : null;
            SellerReliability reliability = seller ? SellerReliability.of(asSeller.getOrDefault(c.id(), List.of())) : null;
            Double sellerScore = reliability == null ? null : reliability.score();
            BigDecimal riskValue = risk == null ? null : BigDecimal.valueOf(risk.score()).setScale(2, RoundingMode.HALF_UP);
            BigDecimal sellerValue = sellerScore == null ? null : BigDecimal.valueOf(sellerScore).setScale(2, RoundingMode.HALF_UP);
            facts.saveRiskScore(c.id(), riskValue, risk == null ? null : risk.tier(), sellerValue, now);
            publishChanges(c, previous.get(c.id()), risk, reliability, now);
            scored++;
        }
        return scored;
    }

    /**
     * Payloads of note 36 §6. {@code CompanyRiskScored} on a tier change or as the heartbeat (unchanged tier, last
     * publication older than {@link #riskHeartbeat}; {@code previousTier == tier}); {@code SellerReliabilityScored} on a badge
     * change (NEW → OK/LOW/EXCLUDED, between bands, or back to NEW when the 90-day orders drop below 5).
     */
    private void publishChanges(FactsDao.Company c, FactsDao.ScoreRow before, KpiMath.BuyerRisk risk,
                                SellerReliability reliability, Instant now) {
        UUID companyId = c.id();
        if (risk != null && (before == null || !risk.tier().equals(before.buyerTier()) || heartbeatDue(before, now))) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("companyId", companyId);
            payload.put("score", risk.score());
            payload.put("tier", risk.tier());
            payload.put("previousTier", before == null ? null : before.buyerTier());
            payload.put("factors", Map.of("kyb", risk.kKyb(), "age", risk.kAge(), "pay", risk.kPay(), "exposure", risk.kExp()));
            payload.put("ageDays", ageDays(c, now));
            payload.put("computedAt", now);
            outbox.write("Company", companyId, TOPIC, "CompanyRiskScored", 1, companyId, payload);
            facts.markRiskPublished(companyId, now);
        }
        if (reliability != null) {
            Double score = reliability.score();
            String badge = badge(score);
            Double old = before == null || before.sellerScore() == null ? null : before.sellerScore().doubleValue();
            // An unscored seller is NEW for every consumer, so a first NEW is not news; any other badge change is.
            if (!badge(old).equals(badge)) {
                Map<String, Object> factors = new LinkedHashMap<>();
                factors.put("otif", reliability.otif());
                factors.put("cancelRate", reliability.cancelRate());
                factors.put("disputeRate", reliability.disputeRate());
                factors.put("readyOnTime", reliability.readyOnTime());
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("companyId", companyId);
                payload.put("score", score);
                payload.put("badge", badge);
                payload.put("factors", factors);
                payload.put("orders90d", reliability.orders());
                payload.put("computedAt", now);
                outbox.write("Company", companyId, TOPIC, "SellerReliabilityScored", 1, companyId, payload);
            }
        }
    }

    private boolean heartbeatDue(FactsDao.ScoreRow before, Instant now) {
        return before.riskPublishedAt() == null || !before.riskPublishedAt().plus(riskHeartbeat).isAfter(now);
    }

    /** Note 36 §3: NEW below 5 orders (no score), EXCLUDED &lt; 40, LOW &lt; 60, otherwise OK. */
    static String badge(Double score) {
        if (score == null) {
            return "NEW";
        }
        return score < 40 ? "EXCLUDED" : score < 60 ? "LOW" : "OK";
    }

    KpiMath.BuyerRisk buyerRisk(FactsDao.Company c, List<OrderRow> orders, Instant now) {
        long ageDays = ageDays(c, now);
        long timeouts = orders.stream().filter(OrderRow::paymentTimeout).count();
        Instant since = now.minus(Duration.ofDays(90));
        List<FactsDao.InvoiceRow> invoices = facts.invoicesOfBuyer(c.id());
        long overdue = invoices.stream().filter(i -> i.overdue() && i.issuedAt() != null && i.issuedAt().isAfter(since)).count();
        BigDecimal open = invoices.stream().filter(i -> !i.cancelled() && i.balance() != null && i.balance().signum() > 0)
                .map(FactsDao.InvoiceRow::balance).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal paid90 = invoices.stream().filter(i -> i.paidAt() != null && i.paidAt().isAfter(since))
                .map(i -> KpiMath.nz(i.paid())).reduce(BigDecimal.ZERO, BigDecimal::add);
        return KpiMath.buyerRisk(c.kybRisk(), ageDays, timeouts, overdue, orders.size(), open,
                paid90.divide(BigDecimal.valueOf(3), 2, RoundingMode.HALF_UP));
    }

    private static long ageDays(FactsDao.Company c, Instant now) {
        Instant since = c.verifiedAt() != null ? c.verifiedAt() : c.registeredAt();
        return since == null ? 0 : Math.max(0, ChronoUnit.DAYS.between(since, now));
    }

    private Map<UUID, FactsDao.Company> companies() {
        Map<UUID, FactsDao.Company> map = new LinkedHashMap<>();
        facts.companies().forEach(c -> map.put(c.id(), c));
        return map;
    }

    // ------------------------------------------------------------------------------------------- read

    @Transactional
    public List<Dto.CompanyRiskScore> companyScores() {
        Map<UUID, FactsDao.ScoreRow> scores = facts.riskScores();
        if (scores.isEmpty()) {
            recompute();
            scores = facts.riskScores();
        }
        Instant now = clock.instant();
        List<Dto.CompanyRiskScore> rows = new ArrayList<>();
        for (FactsDao.Company c : facts.companies()) {
            FactsDao.ScoreRow s = scores.get(c.id());
            if (s == null) {
                continue;
            }
            Dto.ScoreChange change = s.buyerRisk() == null || s.previousBuyerRisk() == null ? null
                    : new Dto.ScoreChange(Math.round(100 - s.previousBuyerRisk().doubleValue()),
                    Math.round(100 - s.buyerRisk().doubleValue()));
            rows.add(new Dto.CompanyRiskScore(c.id().toString(), c.name() == null ? c.id().toString() : c.name(),
                    c.nip() == null ? "" : c.nip(), s.buyerTier(), c.kybRisk() == null ? "MEDIUM" : c.kybRisk(),
                    s.sellerScore() == null ? null : KpiMath.round1(s.sellerScore().doubleValue()), change,
                    ageDays(c, now) < 30,
                    LocalDate.ofInstant(s.updatedAt(), clock.getZone()).toString()));
        }
        rows.sort(Comparator.comparing(Dto.CompanyRiskScore::updatedAt).reversed()
                .thenComparing(Dto.CompanyRiskScore::name));
        return rows;
    }
}
