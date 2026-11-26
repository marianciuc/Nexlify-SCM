package com.marianciuc.nexifly.orders.risk;

import java.util.List;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.orders.web.Roles;
import com.marianciuc.nexifly.orders.web.Views;

/** Risk review queue (frontend {@code api/finance/queries.ts}, SCR-605/606). Route id = order number. */
@RestController
@RequestMapping("/api/v1/risk/reviews")
@PreAuthorize(Roles.RISK_REVIEWER)
public class RiskReviewController {

    private final RiskReviewService reviews;

    public RiskReviewController(RiskReviewService reviews) {
        this.reviews = reviews;
    }

    @PreAuthorize(Roles.RISK_READER)
    @GetMapping
    public List<Views.RiskReview> list() {
        return reviews.list();
    }

    @PreAuthorize(Roles.RISK_READER)
    @GetMapping("/stats")
    public Views.RiskQueueStats stats() {
        return reviews.stats();
    }

    @PreAuthorize(Roles.RISK_READER)
    @GetMapping("/{reviewId}")
    public Views.RiskReview get(@PathVariable String reviewId) {
        return reviews.get(reviewId);
    }

    public record ApproveBody(String condition, String comment) {
    }

    @PostMapping("/{reviewId}/approve")
    public Views.RiskReview approve(@PathVariable String reviewId, @RequestBody ApproveBody body) {
        return reviews.approve(reviewId, body.condition(), body.comment(), by());
    }

    public record RejectBody(String reason, String message) {
    }

    @PostMapping("/{reviewId}/reject")
    public Views.RiskReview reject(@PathVariable String reviewId, @RequestBody RejectBody body) {
        return reviews.reject(reviewId, body.reason(), body.message(), by());
    }

    private static String by() {
        CurrentUser u = TenantContext.require();
        return u.userId() == null ? "SYSTEM" : u.userId().toString();
    }
}
