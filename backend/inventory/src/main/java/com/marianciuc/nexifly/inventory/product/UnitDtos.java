package com.marianciuc.nexifly.inventory.product;

/** Units dictionary and the additional units of a product. */
public final class UnitDtos {

    private UnitDtos() {
    }

    public record UnitView(String code, String label) {
    }

    public record ProductUnitInput(String unitCode, Integer factor, String gtin) {
    }

    public record ProductUnitView(String unitCode, String label, int factor, String gtin) {
    }
}
