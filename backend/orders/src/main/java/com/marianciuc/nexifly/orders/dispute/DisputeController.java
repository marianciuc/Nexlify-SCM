package com.marianciuc.nexifly.orders.dispute;

import java.util.List;
import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.ForbiddenException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.orders.order.OrderService;
import com.marianciuc.nexifly.orders.web.Roles;
import com.marianciuc.nexifly.orders.web.Views;

/**
 * Disputes. Two projections on one path (map §14.1): platform roles get {@code Dispute}; company users get the
 * buyer projection ({@code role=buyer} list, {@code BuyerDisputeDetail} detail). Ids are dispute numbers
 * (SPR/yyyy/mm/nnnn, URL-encoded) or UUIDs.
 */
@RestController
@RequestMapping("/api/v1/disputes")
public class DisputeController {

    private final DisputeService disputes;

    public DisputeController(DisputeService disputes) {
        this.disputes = disputes;
    }

    @GetMapping
    public List<?> list(@RequestParam(required = false) String role,
                        @RequestParam(required = false) UUID buyerCompanyId,
                        @RequestParam(required = false) UUID sellerCompanyId,
                        @RequestParam(required = false) UUID orderId) {
        CurrentUser user = TenantContext.require();
        if ("buyer".equalsIgnoreCase(role) || !OrderService.isPlatform(user)) {
            TenantContext.requireCompanyId();
            return disputes.buyerList(user);
        }
        return disputes.adminList(buyerCompanyId, sellerCompanyId, orderId);
    }

    @GetMapping("/stats")
    @PreAuthorize(Roles.DISPUTE_READER)
    public Views.DisputeStats stats() {
        return disputes.stats();
    }

    @GetMapping("/{id}")
    public Object get(@PathVariable String id) {
        CurrentUser user = TenantContext.require();
        if (OrderService.isPlatform(user)) {
            return disputes.adminGet(id);
        }
        return disputes.buyerGet(id);
    }

    public record AssignBody(String assignee) {
    }

    @PostMapping("/{id}/assign")
    @PreAuthorize(Roles.MODERATOR)
    public Views.Dispute assign(@PathVariable String id, @RequestBody AssignBody body) {
        return disputes.assign(id, body.assignee());
    }

    public record ResolutionBody(String decision, String amount, String justification) {
    }

    @PostMapping("/{id}/resolution")
    @PreAuthorize(Roles.MODERATOR)
    public Views.Dispute resolve(@PathVariable String id, @RequestBody ResolutionBody body) {
        return disputes.resolve(TenantContext.require(), id, body.decision(), body.amount(), body.justification());
    }

    public record MessageBody(String text) {
    }

    @PostMapping("/{id}/messages")
    public Views.DisputeMessage message(@PathVariable String id, @RequestBody MessageBody body) {
        CurrentUser user = TenantContext.require();
        if (user.companyId() == null && !OrderService.isPlatform(user)) {
            throw new ForbiddenException(ErrorCodes.FORBIDDEN_ROLE, "Company or platform role required");
        }
        return disputes.addMessage(user, id, body.text());
    }
}
