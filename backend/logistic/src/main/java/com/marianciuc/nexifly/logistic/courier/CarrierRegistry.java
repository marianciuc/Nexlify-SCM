package com.marianciuc.nexifly.logistic.courier;

import java.util.List;
import java.util.Optional;

/** The carriers of this deployment; new shipments use {@link #active()}, existing ones the carrier they were made with. */
public class CarrierRegistry {

    private final List<CarrierPort> carriers;
    private final CarrierPort active;

    public CarrierRegistry(List<CarrierPort> carriers, CarrierPort active) {
        this.carriers = List.copyOf(carriers);
        this.active = active;
    }

    public CarrierPort active() {
        return active;
    }

    public Optional<CarrierPort> byCode(String code) {
        return carriers.stream().filter(c -> c.code().equals(code)).findFirst();
    }
}
