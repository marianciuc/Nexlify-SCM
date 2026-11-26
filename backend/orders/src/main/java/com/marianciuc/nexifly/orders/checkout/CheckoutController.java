package com.marianciuc.nexifly.orders.checkout;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.web.ProblemDetails;
import com.marianciuc.nexifly.orders.web.Roles;
import com.marianciuc.nexifly.orders.web.Views;

/** Checkout (frontend {@code api/orders/purchase-queries.ts}). */
@RestController
@RequestMapping("/api/v1/checkout")
public class CheckoutController {

    private final CheckoutService checkout;

    public CheckoutController(CheckoutService checkout) {
        this.checkout = checkout;
    }

    @PostMapping("/quote")
    @PreAuthorize(Roles.BUYER)
    public Views.CheckoutQuote quote(@RequestBody CheckoutService.QuoteRequest body) {
        CurrentUser user = TenantContext.require();
        TenantContext.requireCompanyId();
        return checkout.quote(user, body);
    }

    @PostMapping
    @PreAuthorize(Roles.BUYER)
    public ResponseEntity<Views.PlaceOrdersResult> place(@RequestBody CheckoutService.PlaceOrdersRequest body,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(value = "X-User-Email", required = false) String email) {
        CurrentUser user = TenantContext.require();
        TenantContext.requireCompanyId();
        CheckoutService.PlaceResult r = checkout.place(user, body, idempotencyKey, placedBy(user, email));
        return ResponseEntity.status(r.created() ? HttpStatus.CREATED : HttpStatus.OK).body(r.body());
    }

    @GetMapping("/{groupId}/orders")
    @PreAuthorize(Roles.BUYER)
    public List<Views.PurchaseOrder> groupOrders(@PathVariable UUID groupId) {
        return checkout.groupOrders(TenantContext.requireCompanyId(), groupId);
    }

    @ExceptionHandler(DeliveryQuoteChangedException.class)
    public ResponseEntity<ProblemDetail> quoteChanged(DeliveryQuoteChangedException ex) {
        ProblemDetail pd = ProblemDetails.of(HttpStatus.CONFLICT, ex.getCode(), ex.getDetail(), List.of());
        pd.setProperty("changes", ex.getChanges());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(pd);
    }

    static String placedBy(CurrentUser user, String email) {
        if (email != null && !email.isBlank()) return email;
        return user.userId() == null ? "" : user.userId().toString();
    }
}
