package com.marianciuc.nexifly.orders.support;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.orders.pricing.OfferCatalog;
import com.marianciuc.nexifly.orders.pricing.OfferInfo;

/** In-memory inventory: two sellers, three offers. */
public class FakeOfferCatalog implements OfferCatalog {

    public static final UUID BUYER = UUID.fromString("00000000-0000-0000-0000-000000000010");
    public static final UUID AGRO = UUID.fromString("00000000-0000-0000-0000-000000000020");
    public static final UUID MEGA = UUID.fromString("00000000-0000-0000-0000-000000000030");
    public static final String NPK = "offer-npk";
    public static final String PASZA = "offer-pasza";
    public static final String FOLIA = "offer-folia";

    private final Map<String, OfferInfo> offers = new LinkedHashMap<>();

    public FakeOfferCatalog() {
        put(new OfferInfo(NPK, "mp-npk", AGRO, "Agro-Pol", "Szczecin", "8510000020", 82, "ACTIVE",
                List.of(new OfferInfo.Tier(1, new BigDecimal("89.00")), new OfferInfo.Tier(50, new BigDecimal("85.00"))),
                "cennik", 1, 1, "worek", null, 25, "Nawóz NPK 25 kg", "5901234000011", null, null,
                new BigDecimal("62.00"), "wh-agro", "agro-fertilizers"));
        put(new OfferInfo(PASZA, "mp-pasza", AGRO, "Agro-Pol", "Szczecin", "8510000020", 82, "ACTIVE",
                List.of(new OfferInfo.Tier(1, new BigDecimal("64.50"))), "bazowa", 1, 1, "worek", null, 30,
                "Pasza 30 kg", "5901234000028", null, null, new BigDecimal("47.10"), "wh-agro"));
        put(new OfferInfo(FOLIA, "mp-folia", MEGA, "Mega-Trade", "Poznań", "7770000030", 74, "ACTIVE",
                List.of(new OfferInfo.Tier(1, new BigDecimal("42.00"))), "cennik", 6, 6, "rolka", null, 1.5,
                "Folia stretch", "5901234000035", null, null, new BigDecimal("31.40"), "wh-mega"));
    }

    public void put(OfferInfo o) {
        offers.put(o.id(), o);
    }

    @Override
    public Map<String, OfferInfo> findOffers(Collection<String> offerIds, UUID buyerCompanyId) {
        Map<String, OfferInfo> r = new LinkedHashMap<>();
        offerIds.forEach(id -> {
            if (offers.containsKey(id)) r.put(id, offers.get(id));
        });
        return r;
    }
}
