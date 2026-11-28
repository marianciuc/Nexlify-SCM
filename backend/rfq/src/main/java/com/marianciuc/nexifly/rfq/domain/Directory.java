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

    /**
     * {@code moq} / {@code orderMultiple} null = not known yet (row projected before OfferUpserted carried it): that
     * part of the quantity rule is not checked.
     */
    public record Offer(UUID id, UUID sellerCompanyId, UUID masterProductId, String sku, String status,
                        BigDecimal netPrice, BigDecimal unitCost, Integer leadTimeDays, Integer moq,
                        Integer orderMultiple) {

        /** An offer whose order multiple is not known (I11 tests and older call sites). */
        public Offer(UUID id, UUID sellerCompanyId, UUID masterProductId, String sku, String status,
                     BigDecimal netPrice, BigDecimal unitCost, Integer leadTimeDays, Integer moq) {
            this(id, sellerCompanyId, masterProductId, sku, status, netPrice, unitCost, leadTimeDays, moq, null);
        }

        public boolean active() {
            return "ACTIVE".equals(status);
        }

        /** I5 / I11: a quantity below the offer MOQ cannot be bid or awarded (unknown MOQ → allowed). */
        public boolean belowMoq(BigDecimal quantity) {
            return moq != null && quantity != null && quantity.compareTo(BigDecimal.valueOf(moq)) < 0;
        }

        /** I5: a bid quantity is a whole number of order multiples (unknown or 1 → any quantity). */
        public boolean offMultiple(BigDecimal quantity) {
            return orderMultiple != null && orderMultiple > 1 && quantity != null
                    && quantity.remainder(BigDecimal.valueOf(orderMultiple)).signum() != 0;
        }
    }
}
