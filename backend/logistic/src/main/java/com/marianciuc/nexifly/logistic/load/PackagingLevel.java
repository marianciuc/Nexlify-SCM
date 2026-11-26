package com.marianciuc.nexifly.logistic.load;

/**
 * One level of a product logistics profile (inventory `ProductLogisticsProfileChanged.packaging[]`).
 *
 * @param level         UNIT, CARTON or PALLET
 * @param unitsPerLevel sales units in one package of this level
 * @param palletType    EUR or IND (PALLET only)
 */
public record PackagingLevel(String level, int unitsPerLevel, String palletType, int lengthMm, int widthMm,
                             int heightMm, double grossWeightKg, boolean stackable, int maxStackLayers,
                             boolean thisSideUp, boolean fragile) {

    public boolean is(String name) {
        return name.equalsIgnoreCase(level);
    }

    public double volumeM3() {
        return lengthMm / 1000.0 * widthMm / 1000.0 * heightMm / 1000.0;
    }
}
