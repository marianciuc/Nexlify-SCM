package com.marianciuc.nexifly.billing.company;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** users billing-profile response shape (identity lane contract). */
class UsersClientParseTest {

    @Test
    void parsesUsersBillingProfile() {
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000020");
        var node = JsonMapper.builder().build().readTree("""
                {"companyId":"00000000-0000-0000-0000-000000000020","name":"Agro-Pol sp. z o.o.","nip":"7122903451",
                 "address":{"street":"ul. Zemborzycka 112","postalCode":"20-445","city":"Lublin","country":"PL"},
                 "iban":"PL27114020040000300201355387","bankName":"Santander","email":"faktury@agropol.pl",
                 "kybRisk":"LOW","verified":true,"status":"VERIFIED","verifiedAt":"2025-03-20T10:00:00Z","blocked":false}""");
        CompanyProfile p = UsersClient.parse(id, node).orElseThrow();
        assertThat(p.getName()).isEqualTo("Agro-Pol sp. z o.o.");
        assertThat(p.getNip()).isEqualTo("7122903451");
        assertThat(p.getAddress()).isEqualTo("ul. Zemborzycka 112, 20-445 Lublin");
        assertThat(p.getIban()).isEqualTo("PL27114020040000300201355387");
        assertThat(p.getEmail()).isEqualTo("faktury@agropol.pl");
        assertThat(p.getKybRisk()).isEqualTo("LOW");
        assertThat(p.isKybVerified()).isTrue();
        assertThat(p.getVerifiedAt()).hasToString("2025-03-20T10:00:00Z");
    }

    @Test
    void incompleteProfileIsIgnored() {
        var node = JsonMapper.builder().build().readTree("{\"companyId\":\"x\",\"name\":\"No NIP\"}");
        assertThat(UsersClient.parse(UUID.randomUUID(), node)).isEmpty();
    }
}
