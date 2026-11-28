package com.marianciuc.nexifly.integration.registry;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;

import com.marianciuc.nexifly.integration.registry.adapter.RegistryAdapters;
import com.marianciuc.nexifly.integration.registry.adapter.RegistryTransport;
import com.marianciuc.nexifly.integration.registry.adapter.RegistryTransports;
import org.junit.jupiter.api.Test;

/**
 * BL-54: the KRS adapter on the shape the live api-krs.ms.gov.pl actually returns (trimmed from the 2026-11-28 answer
 * for KRS 0000028860; the registry itself masks representatives' names and PESEL).
 */
class KrsLiveFormatTest {

    private static final String LIVE_BODY = """
            {"odpis":{"rodzaj":"Aktualny",
              "naglowekA":{"rejestr":"RejP","numerKRS":"0000028860","stanZDnia":"09.10.2026",
                           "dataRejestracjiWKRS":"19.07.2001"},
              "dane":{
                "dzial1":{
                  "danePodmiotu":{"formaPrawna":"SPÓŁKA AKCYJNA",
                                  "identyfikatory":{"regon":"61018820100000","nip":"7740001454"},
                                  "nazwa":"ORLEN SPÓŁKA AKCYJNA"},
                  "siedzibaIAdres":{"adres":{"ulica":"CHEMIKÓW","nrDomu":"7","miejscowosc":"PŁOCK",
                                             "kodPocztowy":"09-411","poczta":"PŁOCK-BIAŁA","kraj":"POLSKA"}}},
                "dzial2":{"reprezentacja":{"nazwaOrganu":"ZARZĄD","sklad":[
                  {"nazwisko":{"nazwiskoICzlon":"F*****"},"imiona":{"imie":"I*******"},
                   "identyfikator":{"pesel":"5**********"},"funkcjaWOrganie":"PREZES ZARZĄDU","czyZawieszona":false}]}},
                "dzial6":{"polaczeniePodzialPrzeksztalcenie":[{"opis":"..."}]}}}}
            """;

    private RegistryRecord extract(String body) {
        RegistryTransport live = (registry, path) -> new RegistryTransport.Reply(200, body);
        RegistryTransports t = RegistryFixtures.transports("LIVE", null, live);
        return new RegistryAdapters.KrsAdapter(t, RegistryFixtures.JSON, RegistryFixtures.CLOCK)
                .extract("0000028860").orElseThrow();
    }

    @Test
    void mapsTheLiveExtract() {
        RegistryRecord r = extract(LIVE_BODY);

        assertThat(r.legalName()).isEqualTo("ORLEN SPÓŁKA AKCYJNA");
        assertThat(r.legalForm()).isEqualTo("S.A.");
        assertThat(r.regon()).isEqualTo("610188201");
        assertThat(r.startDate()).isEqualTo(LocalDate.of(2001, 7, 19));
        assertThat(r.address().street()).isEqualTo("Chemików 7");
        assertThat(r.address().postalCode()).isEqualTo("09-411");
        assertThat(r.address().city()).isEqualTo("Płock");
        assertThat(r.representatives()).singleElement()
                .satisfies(p -> assertThat(p.function()).isEqualTo("PREZES ZARZĄDU"));
        assertThat(r.flags()).as("a past merger is not a risk flag").isEmpty();
        assertThat(r.active()).isTrue();
    }

    @Test
    void flatNumberAndVillageAddresses() {
        RegistryRecord flat = extract(LIVE_BODY.replace("\"nrDomu\":\"7\"", "\"nrDomu\":\"7\",\"nrLokalu\":\"12\"")
                .replace("\"ulica\":\"CHEMIKÓW\"", "\"ulica\":\"UL. JANA PAWŁA\""));
        assertThat(flat.address().street()).isEqualTo("ul. Jana Pawła 7/12");

        RegistryRecord village = extract(LIVE_BODY.replace("\"ulica\":\"CHEMIKÓW\",", "")
                .replace("\"miejscowosc\":\"PŁOCK\"", "\"miejscowosc\":\"WOLA RANIŻOWSKA\""));
        assertThat(village.address().street()).isEqualTo("Wola Raniżowska 7");
    }

    @Test
    void nonMainUnitRegonIsKept() {
        assertThat(extract(LIVE_BODY.replace("61018820100000", "61018820100123")).regon()).isEqualTo("61018820100123");
    }
}
