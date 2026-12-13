package com.marianciuc.nexifly.orders.domain.entity;

/** Who carries a marketplace order (WS-6 §5.12–5.13): the platform fleet or the seller's own fleet. */
public final class DeliveryModes {

    public static final String PLATFORM = "PLATFORM";
    public static final String SELLER = "SELLER";

    private DeliveryModes() {
    }

    public static boolean isSeller(String mode) {
        return SELLER.equals(mode);
    }
}
