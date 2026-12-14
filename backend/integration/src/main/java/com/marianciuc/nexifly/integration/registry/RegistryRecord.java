package com.marianciuc.nexifly.integration.registry;

import java.time.LocalDate;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Canonical registry record (note 37 §3, published language integration → users). Every adapter fills only what its
 * registry knows; {@code null} = "this registry does not say". Raw registry answers never leave integration (ACL).
 *
 * @param ibanAssigned VAT white list only: is the requested IBAN on the taxpayer's account list
 * @param vatEuValid   VIES only
 * @param flags        LIQUIDATION | BANKRUPTCY | RESTRUCTURING | SUSPENDED
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RegistryRecord(
        Boolean found,
        Boolean active,
        String legalName,
        String legalForm,
        Address address,
        String regon,
        String krs,
        String pkd,
        LocalDate startDate,
        LocalDate endDate,
        String statusVat,
        List<String> ibans,
        Boolean ibanAssigned,
        List<Representative> representatives,
        List<String> flags,
        Boolean vatEuValid,
        /** REGON entity type: P = legal entity (→ KRS), F = natural person (→ CEIDG). */
        String entityType) {

    public record Address(String street, String postalCode, String city) {
    }

    public record Representative(String firstName, String lastName, String function) {
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Small builder: adapters set only the fields their registry provides. */
    public static final class Builder {
        private Boolean found = true;
        private Boolean active;
        private String legalName;
        private String legalForm;
        private Address address;
        private String regon;
        private String krs;
        private String pkd;
        private LocalDate startDate;
        private LocalDate endDate;
        private String statusVat;
        private List<String> ibans;
        private Boolean ibanAssigned;
        private List<Representative> representatives;
        private List<String> flags;
        private Boolean vatEuValid;
        private String entityType;

        public Builder active(Boolean v) { active = v; return this; }
        public Builder legalName(String v) { legalName = v; return this; }
        public Builder legalForm(String v) { legalForm = v; return this; }
        public Builder address(Address v) { address = v; return this; }
        public Builder regon(String v) { regon = v; return this; }
        public Builder krs(String v) { krs = v; return this; }
        public Builder pkd(String v) { pkd = v; return this; }
        public Builder startDate(LocalDate v) { startDate = v; return this; }
        public Builder endDate(LocalDate v) { endDate = v; return this; }
        public Builder statusVat(String v) { statusVat = v; return this; }
        public Builder ibans(List<String> v) { ibans = v == null ? null : List.copyOf(v); return this; }
        public Builder ibanAssigned(Boolean v) { ibanAssigned = v; return this; }
        public Builder representatives(List<Representative> v) { representatives = v == null ? null : List.copyOf(v); return this; }
        public Builder flags(List<String> v) { flags = v == null ? null : List.copyOf(v); return this; }
        public Builder vatEuValid(Boolean v) { vatEuValid = v; return this; }
        public Builder entityType(String v) { entityType = v; return this; }

        public RegistryRecord build() {
            return new RegistryRecord(found, active, legalName, legalForm, address, regon, krs, pkd, startDate, endDate,
                    statusVat, ibans, ibanAssigned, representatives, flags, vatEuValid, entityType);
        }
    }
}
