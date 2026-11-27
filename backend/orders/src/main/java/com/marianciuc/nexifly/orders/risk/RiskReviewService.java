package com.marianciuc.nexifly.orders.risk;

import static com.marianciuc.nexifly.orders.web.Views.money;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.orders.domain.OrderErrors;
import com.marianciuc.nexifly.orders.domain.OrderStatus;
import com.marianciuc.nexifly.orders.domain.SagaStep;
import com.marianciuc.nexifly.orders.domain.entity.CompanyRiskEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderSagaEn;
import com.marianciuc.nexifly.orders.domain.entity.RiskReviewEn;
import com.marianciuc.nexifly.orders.saga.SagaMessages;
import com.marianciuc.nexifly.orders.repository.CompanyRiskRepository;
import com.marianciuc.nexifly.orders.repository.OrderRepository;
import com.marianciuc.nexifly.orders.repository.RiskReviewRepository;
import com.marianciuc.nexifly.orders.saga.OrderSagaOrchestrator;
import com.marianciuc.nexifly.orders.saga.RiskReviewTimeouts;
import com.marianciuc.nexifly.orders.web.Views;

/**
 * Manual review queue of DRAFT orders held by RiskPolicy (note 36 §4, map: risk reviews belong to orders).
 * APPROVE → T3 (DRAFT → SUBMITTED, reservation starts); REJECT or 24 h without decision → CANCELLED{RISK_REJECTED}.
 */
@Service
public class RiskReviewService implements RiskReviewTimeouts {

    private final RiskReviewRepository reviews;
    private final OrderRepository orders;
    private final CompanyRiskRepository risks;
    private final OrderSagaOrchestrator saga;
    private final SagaMessages messages;
    private final Clock clock;

    public RiskReviewService(RiskReviewRepository reviews, OrderRepository orders, CompanyRiskRepository risks,
                             OrderSagaOrchestrator saga, SagaMessages messages, Clock clock) {
        this.reviews = reviews;
        this.orders = orders;
        this.risks = risks;
        this.saga = saga;
        this.messages = messages;
        this.clock = clock;
    }

    /** Called by checkout for a MANUAL_REVIEW decision. */
    public RiskReviewEn hold(OrderEn order, RiskPolicy.Result result, RiskPolicy.BuyerRisk buyer) {
        RiskReviewEn r = new RiskReviewEn();
        r.setId(UUID.randomUUID());
        r.setOrderId(order.getId());
        r.setRules(String.join(",", result.rules()));
        r.setBuyerTier(result.effectiveTier());
        r.setBuyerScore(buyer == null || buyer.score() == null ? 0 : buyer.score());
        r.setAmountGross(order.getTotalGross());
        r.setHeldAt(clock.instant());
        r.setStatus(RiskReviewEn.PENDING);
        reviews.save(r);
        messages.riskReviewRequested(order, r.getId(), result.rules());
        return r;
    }

    @Transactional(readOnly = true)
    public List<Views.RiskReview> list() {
        return reviews.findAllByOrderByHeldAtDesc().stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public Views.RiskReview get(String id) {
        return view(find(id));
    }

    @Transactional(readOnly = true)
    public Views.RiskQueueStats stats() {
        Instant weekAgo = clock.instant().minus(Duration.ofDays(7));
        List<RiskReviewEn> decided = reviews.findAll().stream()
                .filter(r -> r.getDecidedAt() != null && r.getDecidedAt().isAfter(weekAgo)).toList();
        List<Long> minutes = decided.stream()
                .map(r -> Duration.between(r.getHeldAt(), r.getDecidedAt()).toMinutes()).sorted().toList();
        int median = minutes.isEmpty() ? 0 : minutes.get(minutes.size() / 2).intValue();
        int approved = (int) decided.stream().filter(r -> RiskReviewEn.APPROVED.equals(r.getStatus())).count();
        return new Views.RiskQueueStats(median, 0, approved, decided.size());
    }

    @Transactional
    public Views.RiskReview approve(String id, String condition, String comment, String by) {
        RiskReviewEn r = pending(id);
        OrderEn order = orders.findById(r.getOrderId()).orElseThrow(OrderErrors::orderNotFound);
        Instant now = clock.instant();
        r.setStatus(RiskReviewEn.APPROVED);
        r.setDecidedAt(now);
        r.setDecidedBy(by);
        r.setApproveCondition(condition == null ? "NONE" : condition);
        r.setComment(comment == null ? "" : comment);
        saga.transition(order, order.submit(now, by, "Zatwierdzono ryzyko"));
        order.setPaymentDueAt(now.plus(Duration.ofHours(order.getPaymentWindowHours())));
        OrderSagaEn s = saga.saga(order);
        saga.startReservation(order, s);
        messages.riskReviewDecided(order, r.getId(), "APPROVE", by);
        return view(r);
    }

    @Transactional
    public Views.RiskReview reject(String id, String reason, String message, String by) {
        RiskReviewEn r = pending(id);
        OrderEn order = orders.findById(r.getOrderId()).orElseThrow(OrderErrors::orderNotFound);
        r.setStatus(RiskReviewEn.REJECTED);
        r.setDecidedAt(clock.instant());
        r.setDecidedBy(by);
        r.setRejectReason(reason == null ? "OTHER" : reason);
        r.setComment(message == null ? "" : message);
        saga.cancel(order, "RISK_REJECTED", message, by, "PLATFORM", "Odrzucono (ryzyko)", false);
        messages.riskReviewDecided(order, r.getId(), "REJECT", by);
        return view(r);
    }

    /** Saga timeout of RISK_REVIEW: 24 h without a decision → CANCELLED. */
    @Override
    public void autoReject(OrderEn order) {
        if (order.getStatus() != OrderStatus.DRAFT) {
            saga.saga(order).moveTo(SagaStep.DONE, null, clock.instant());
            return;
        }
        reviews.findByOrderId(order.getId()).ifPresent(r -> {
            r.setStatus(RiskReviewEn.REJECTED);
            r.setDecidedAt(clock.instant());
            r.setDecidedBy("SYSTEM");
            r.setRejectReason("OTHER");
            r.setComment("Brak decyzji w ciągu 24 h");
            messages.riskReviewDecided(order, r.getId(), "REJECT", "SYSTEM");
        });
        saga.cancel(order, "RISK_REJECTED", "Brak decyzji w ciągu 24 h", "SYSTEM", "SYSTEM", "Automatyczne odrzucenie", false);
    }

    // ------------------------------------------------------------------------------------ helpers

    private RiskReviewEn pending(String id) {
        RiskReviewEn r = find(id);
        if (!RiskReviewEn.PENDING.equals(r.getStatus())) {
            throw OrderErrors.conflict(OrderErrors.RISK_REVIEW_DECIDED, "Risk review already decided");
        }
        return r;
    }

    /** Accepts the review id, the order id or the order number (route id = order number). */
    private RiskReviewEn find(String id) {
        try {
            UUID uuid = UUID.fromString(id);
            return reviews.findById(uuid).or(() -> reviews.findByOrderId(uuid)).orElseThrow(OrderErrors::orderNotFound);
        } catch (IllegalArgumentException notUuid) {
            OrderEn order = orders.findByOrderNumber(id).orElseThrow(OrderErrors::orderNotFound);
            return reviews.findByOrderId(order.getId()).orElseThrow(OrderErrors::orderNotFound);
        }
    }

    private Views.RiskReview view(RiskReviewEn r) {
        OrderEn o = orders.findById(r.getOrderId()).orElseThrow(OrderErrors::orderNotFound);
        CompanyRiskEn risk = risks.findById(o.getBuyerCompanyId()).orElse(null);
        int score = risk != null && risk.getScore() != null ? risk.getScore().intValue() : r.getBuyerScore();
        Views.RiskBuyer buyer = new Views.RiskBuyer(o.getBuyerCompanyId().toString(), o.getBuyerName(), o.getBuyerNip(),
                r.getBuyerTier(), score, money(BigDecimal.ZERO), money(o.unpaidGross()), "przelew");
        List<Views.RiskRuleHit> rules = new ArrayList<>();
        for (String code : Arrays.stream(r.getRules().split(",")).filter(s -> !s.isBlank()).toList()) {
            rules.add(ruleHit(code, o, r));
        }
        List<Views.RiskScoreFactor> factors = List.of(
                new Views.RiskScoreFactor("Tier " + r.getBuyerTier(), score),
                new Views.RiskScoreFactor("Kwota zamówienia", -Math.min(30, o.getTotalGross().intValue() / 5000)));
        List<Views.RiskFactorRow> rows = List.of(
                new Views.RiskFactorRow("Tier kupującego", r.getBuyerTier(), 0),
                new Views.RiskFactorRow("Wiek firmy (dni)", risk == null || risk.getAgeDays() == null ? "—"
                        : risk.getAgeDays().toString(), 0),
                new Views.RiskFactorRow("Kwota brutto", money(o.getTotalGross()), 0));
        Views.RiskDecision decision = r.getDecidedAt() == null ? null : new Views.RiskDecision(r.getDecidedAt(),
                r.getDecidedBy(), r.getApproveCondition(), r.getRejectReason(), r.getComment() == null ? "" : r.getComment());
        return new Views.RiskReview(o.getOrderNumber(), o.getId().toString(), o.getOrderNumber(), buyer,
                o.getSellerName(), money(r.getAmountGross()), rules, factors, rows, r.getHeldAt(), r.getStatus(),
                decision, "order");
    }

    private static Views.RiskRuleHit ruleHit(String code, OrderEn o, RiskReviewEn r) {
        return switch (code) {
            case "R1" -> new Views.RiskRuleHit(code, "Tier D", "Kupujący w tierze D wymaga ręcznej weryfikacji", "CRITICAL");
            case "R2" -> new Views.RiskRuleHit(code, "Limit kwoty zamówienia",
                    "Kwota " + money(o.getTotalGross()) + " PLN przekracza limit tieru " + r.getBuyerTier(), "HIGH");
            case "R3" -> new Views.RiskRuleHit(code, "Nowa firma", "Firma młodsza niż 30 dni, zamówienie > 10 000 PLN", "HIGH");
            case "R8" -> new Views.RiskRuleHit(code, "Brak aktualnej oceny", "Projekcja ryzyka nieaktualna — przyjęto tier C", "HIGH");
            default -> new Views.RiskRuleHit(code, code, "", "HIGH");
        };
    }
}
