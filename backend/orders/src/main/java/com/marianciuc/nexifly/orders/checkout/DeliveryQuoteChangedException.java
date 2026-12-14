package com.marianciuc.nexifly.orders.checkout;

import java.util.List;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.orders.domain.OrderErrors;

/** 409 DELIVERY_QUOTE_CHANGED with {@code changes[{sellerId, sellerName, oldPrice, newPrice}]} (DLG-103). */
public class DeliveryQuoteChangedException extends ConflictException {

    public record Change(String sellerId, String sellerName, String oldPrice, String newPrice) {
    }

    private final transient List<Change> changes;

    public DeliveryQuoteChangedException(List<Change> changes) {
        super(OrderErrors.DELIVERY_QUOTE_CHANGED, "Delivery price changed by more than the tolerance");
        this.changes = List.copyOf(changes);
    }

    public List<Change> getChanges() {
        return changes;
    }
}
