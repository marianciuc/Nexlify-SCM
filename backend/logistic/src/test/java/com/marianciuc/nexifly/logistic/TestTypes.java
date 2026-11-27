package com.marianciuc.nexifly.logistic;

import java.math.BigDecimal;
import java.util.List;

import com.marianciuc.nexifly.logistic.domain.VehicleTypeEn;
import com.marianciuc.nexifly.logistic.hos.CrewPlanner;

/** Vehicle type catalogue as seeded by V2 (vault 21 §4.4). */
public final class TestTypes {

    private TestTypes() {
    }

    /** Crew rates as the {@code nexlify.logistic.crew.*} defaults: 180 PLN / rest, 45 PLN/h second driver, × 1.5. */
    public static CrewPlanner.Rates crewRates() {
        return new CrewPlanner.Rates(new BigDecimal("180.00"), new BigDecimal("45.00"), new BigDecimal("1.5"));
    }

    public static VehicleTypeEn type(String code, String cls, int payload, int pallets, int length, int width, int height,
                                     double volume, String fixed, String perKm, String perHour, int order) {
        VehicleTypeEn t = new VehicleTypeEn();
        t.setCode(code);
        t.setLabel(code);
        t.setPlanClass(cls);
        t.setPayloadKg(payload);
        t.setPallets(pallets);
        t.setLengthMm(length);
        t.setWidthMm(width);
        t.setHeightMm(height);
        t.setVolumeM3(volume);
        t.setProfile(cls.equals("VAN") ? "car" : "truck");
        t.setFixedCost(new BigDecimal(fixed));
        t.setRatePerKm(new BigDecimal(perKm));
        t.setRatePerHour(new BigDecimal(perHour));
        t.setSortOrder(order);
        return t;
    }

    public static VehicleTypeEn van() {
        return type("VAN_3_5T", "VAN", 1100, 8, 4850, 2100, 2300, 23.4, "120.00", "1.10", "55.00", 1);
    }

    public static VehicleTypeEn truck() {
        return type("TRUCK_12T", "TRUCK", 6000, 15, 7200, 2450, 2500, 44.1, "250.00", "3.10", "70.00", 2);
    }

    public static VehicleTypeEn semi() {
        return type("SEMI_13_6", "SEMI", 24000, 33, 13600, 2480, 2700, 91.1, "400.00", "4.20", "85.00", 3);
    }

    public static List<VehicleTypeEn> all() {
        return List.of(van(), truck(), semi());
    }
}
