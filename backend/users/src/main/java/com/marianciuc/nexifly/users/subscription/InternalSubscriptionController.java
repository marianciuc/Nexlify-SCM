package com.marianciuc.nexifly.users.subscription;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.commons.plan.Plan;
import com.marianciuc.nexifly.commons.plan.PlanModule;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** billing → users (system identity only): a plan was paid / its provider subscription ended (WS-8). */
@RestController
@PreAuthorize("hasRole('SYSTEM_INTERNAL')")
public class InternalSubscriptionController {

    public record Paid(@NotNull Plan plan, List<PlanModule> modules, String paymentRef) {
    }

    public record Cancelled(String paymentRef) {
    }

    private final SubscriptionService subscriptions;

    public InternalSubscriptionController(SubscriptionService subscriptions) {
        this.subscriptions = subscriptions;
    }

    /** Idempotent: the same plan and modules again changes nothing. */
    @PostMapping("/api/v1/internal/users/subscriptions/{companyId}/activate")
    public ResponseEntity<Void> activate(@PathVariable UUID companyId, @Valid @RequestBody Paid body) {
        Set<PlanModule> modules = body.modules() == null ? null : body.modules().stream().collect(Collectors.toSet());
        subscriptions.activatePaid(companyId, body.plan(), modules);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/api/v1/internal/users/subscriptions/{companyId}/cancel")
    public SubscriptionDtos.CancelOutcome cancel(@PathVariable UUID companyId, @RequestBody(required = false) Cancelled body) {
        return subscriptions.cancelPaid(companyId);
    }
}
