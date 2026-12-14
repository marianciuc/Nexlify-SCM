package com.marianciuc.nexifly.billing.company;

import java.util.UUID;

/** Company requisites as carried by a command payload ({@code seller}/{@code buyer} objects); all but id optional. */
public record CompanyData(UUID companyId, String name, String nip, String address, String iban) {

    public boolean complete() {
        return companyId != null && name != null && !name.isBlank() && nip != null && !nip.isBlank();
    }
}
