package com.marianciuc.nexifly.inventory.partner;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Request/response shapes of {@code /api/v1/inventory/counterparties}. */
public final class CounterpartyDtos {

    private CounterpartyDtos() {
    }

    public record CounterpartyInput(String name, String shortName, String nip, String regon, String krs,
                                    String street, String postalCode, String city, String country, String email,
                                    String phone, Boolean isCustomer, Boolean isSupplier, Integer paymentTermDays,
                                    BigDecimal discountPct, UUID priceListId, String note) {
    }

    /** {@code platformCompanyName}: the public name of the platform company with this NIP, never more. */
    public record CounterpartyView(String id, String name, String shortName, String nip, String regon, String krs,
                                   String street, String postalCode, String city, String country, String email,
                                   String phone, boolean isCustomer, boolean isSupplier, int paymentTermDays,
                                   BigDecimal discountPct, UUID priceListId, String note, String status,
                                   String vatStatus, Instant registryCheckedAt, String platformCompanyName,
                                   Instant createdAt, Instant updatedAt) {
    }
}
