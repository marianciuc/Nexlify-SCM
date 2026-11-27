package com.marianciuc.nexifly.orders.order;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.orders.checkout.CheckoutService;
import com.marianciuc.nexifly.orders.dispute.DisputeService;
import com.marianciuc.nexifly.orders.web.Roles;

/**
 * Orders (frontend {@code purchase-queries.ts}, {@code sales-queries.ts}). {@code role=seller} selects the seller
 * projection ({@code SalesOrder}); otherwise the buyer projection ({@code PurchaseOrder}). Lists are bare arrays.
 */
@RestController
@RequestMapping("/api/v1/orders")
public class OrderController {

    private final OrderService orders;
    private final DisputeService disputes;
    private final CheckoutService checkout;

    public OrderController(OrderService orders, DisputeService disputes, CheckoutService checkout) {
        this.orders = orders;
        this.disputes = disputes;
        this.checkout = checkout;
    }

    /** Bare array (TS {@code PurchaseOrder[]} / {@code SalesOrder[]}), bounded by {@link OrderListQuery}. */
    @GetMapping
    public List<?> list(@RequestParam(required = false) String role, @RequestParam(required = false) Integer page,
                        @RequestParam(required = false) Integer size, @RequestParam(required = false) String status,
                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        CurrentUser user = TenantContext.require();
        OrderListQuery q = orders.listQuery(page, size, status, from, to);
        if ("seller".equalsIgnoreCase(role)) {
            TenantContext.requireCompanyId();
            return orders.sellerOrders(user, q);
        }
        if (user.companyId() == null && !OrderService.isPlatform(user)) TenantContext.requireCompanyId();
        return orders.buyerOrders(user, q);
    }

    @GetMapping("/{orderId}")
    public Object get(@PathVariable UUID orderId, @RequestParam(required = false) String role) {
        CurrentUser user = TenantContext.require();
        if ("seller".equalsIgnoreCase(role)) {
            return orders.sellerOrder(orderId);
        }
        return orders.buyerOrder(user, orderId);
    }

    public record CancelBody(String reason, String message, String actor) {
    }

    /** Buyer: {@code {reason}} → PurchaseOrder; seller: {@code {reason, message, actor:'SELLER'}} → 204. */
    @PostMapping("/{orderId}/cancel")
    @PreAuthorize(Roles.BUYER_OR_SELLER)
    public ResponseEntity<?> cancel(@PathVariable UUID orderId, @RequestBody(required = false) CancelBody body) {
        CurrentUser user = TenantContext.require();
        CancelBody b = body == null ? new CancelBody(null, null, null) : body;
        if ("SELLER".equalsIgnoreCase(b.actor())) {
            orders.cancelBySeller(user, orderId, b.reason(), b.message());
            return ResponseEntity.noContent().build();
        }
        return ResponseEntity.ok(orders.cancelByBuyer(user, orderId, b.reason()));
    }

    /**
     * T3: the buyer submits a reviewed ERP-import draft (note 08 §7) → PurchaseOrder (SUBMITTED, saga started; or
     * still DRAFT with {@code riskReview=true} when RiskPolicy asks for a manual review). 404 foreign, 409 not DRAFT.
     */
    @PostMapping("/{orderId}/submit")
    @PreAuthorize(Roles.BUYER)
    public Object submit(@PathVariable UUID orderId) {
        CurrentUser user = TenantContext.require();
        TenantContext.requireCompanyId();
        return checkout.submitDraft(user, orderId, user.email());
    }

    @PatchMapping("/{orderId}/confirm")
    @PreAuthorize(Roles.BUYER)
    public Object confirm(@PathVariable UUID orderId) {
        return orders.confirmReceipt(TenantContext.require(), orderId);
    }

    @PostMapping("/{orderId}/disputes")
    @PreAuthorize(Roles.BUYER)
    public Object openDispute(@PathVariable UUID orderId, @RequestBody DisputeService.OpenDisputeInput body) {
        return disputes.open(TenantContext.require(), orderId, body);
    }

    public record DisputeResponseBody(String position, String comment, List<String> attachments) {
    }

    @PostMapping("/{orderId}/dispute/response")
    @PreAuthorize(Roles.SELLER)
    public ResponseEntity<Void> disputeResponse(@PathVariable UUID orderId, @RequestBody DisputeResponseBody body) {
        disputes.sellerResponse(TenantContext.require(), orderId, body.position(), body.comment(), body.attachments());
        return ResponseEntity.noContent().build();
    }
}
