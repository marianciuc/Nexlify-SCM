package com.marianciuc.nexifly.rfq.domain;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Read models fed by other services' events (companies, master products, seller offers). */
public final class Directory {
    private Directory() {
    }

    /** NEW sellers without a reliability score are ranked with S_s = 70 (note 23 §4.2). */
    public static final double NEW_SELLER_RELIABILITY = 70;

    public record Company(UUID id, String name, String legalName, String city, String nip, boolean buyer,
                          boolean seller, boolean verified, boolean blocked, Double reliability, Double onTimePct,
                          Double claimsPct, Double leadTimeDays, boolean quotesDescriptive, List<String> categories,
                          String locationId, String locationName, String locationAddress, String locationCity) {

        public static Company unknown(UUID id) {
            return new Company(id, "", "", "", null, false, false, true, false, null, null, null, null, true,
                    List.of(), null, null, null, null);
        }

        public double reliabilityOrNew() {
            return reliability == null ? NEW_SELLER_RELIABILITY : reliability;
        }

        public String displayName() {
            return name == null || name.isBlank() ? "Firma " + id.toString().substring(0, 8) : name;
        }
    }

    public record Product(UUID id, String name, String gtin, String category, String unit, String status) {
    }

    /** {@code moq} null = not known yet (row projected before OfferUpserted carried it): no MOQ check. */
    public record Offer(UUID id, UUID sellerCompanyId, UUID masterProductId, String sku, String status,
                        BigDecimal netPrice, BigDecimal unitCost, Integer leadTimeDays, Integer moq) {
        public boolean active() {
            return "ACTIVE".equals(status);
        }

        /** I11: a quantity below the offer MOQ cannot be awarded (unknown MOQ → allowed). */
        public boolean belowMoq(BigDecimal quantity) {
            return moq != null && quantity != null && quantity.compareTo(BigDecimal.valueOf(moq)) < 0;
        }
    }
}
