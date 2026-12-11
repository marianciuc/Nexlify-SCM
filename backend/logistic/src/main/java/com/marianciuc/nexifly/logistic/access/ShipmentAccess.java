package com.marianciuc.nexifly.logistic.access;

import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentKind;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;

/**
 * Who may read a shipment from the order side (WS-6 §5.15). A {@code DIRECT} shipment (own delivery of a direct sale)
 * has one company: the seller, which is also the carrier; the counterparty and the moderator never see it.
 */
public final class ShipmentAccess {

    private static final Set<String> CARRIER_STAFF = Set.of("LOGISTICS_PLANNER", "LOGISTICS_OPERATOR", "HUB_OPERATOR",
            "PLATFORM_ADMIN", "FLEET_MANAGER", "COMPANY_ADMIN");

    private ShipmentAccess() {
    }

    /** Seller, or the buyer of an order shipment. */
    public static boolean party(CurrentUser user, ShipmentEn s) {
        return seller(user, s) || (s.getKind() != ShipmentKind.DIRECT && same(user, s.getBuyerCompanyId()));
    }

    public static boolean seller(CurrentUser user, ShipmentEn s) {
        return same(user, s.getSellerCompanyId());
    }

    /** The caller's company carries the shipment. */
    public static boolean carrier(CurrentUser user, ShipmentEn s) {
        return same(user, s.getCarrierCompanyId());
    }

    public static boolean moderator(CurrentUser user, ShipmentEn s) {
        return user.hasRole("PLATFORM_MODERATOR") && s.getKind() != ShipmentKind.DIRECT;
    }

    /** Proof of delivery: the parties, the fleet staff of the carrier, the moderator. The trip's driver is extra. */
    public static boolean pod(CurrentUser user, ShipmentEn s) {
        return party(user, s) || moderator(user, s)
                || (carrier(user, s) && user.roles().stream().anyMatch(CARRIER_STAFF::contains));
    }

    private static boolean same(CurrentUser user, UUID company) {
        return user.companyId() != null && user.companyId().equals(company);
    }
}
