package com.marianciuc.nexifly.inventory.partner;

import java.util.UUID;

/** What billing keeps of a counterparty (settlement snapshot); JSON names are a contract with billing's client. */
public record CounterpartyRefView(UUID id, String name, String shortName, String nip, String street, String postalCode,
                                  String city, String country, boolean isCustomer, boolean isSupplier, String status,
                                  int paymentTermDays) {

    static CounterpartyRefView of(Counterparty c) {
        return new CounterpartyRefView(c.getId(), c.getName(), c.getShortName(), c.getNip(), c.getStreet(),
                c.getPostalCode(), c.getCity(), c.getCountry(), c.isCustomer(), c.isSupplier(), c.getStatus(),
                c.getPaymentTermDays());
    }
}
