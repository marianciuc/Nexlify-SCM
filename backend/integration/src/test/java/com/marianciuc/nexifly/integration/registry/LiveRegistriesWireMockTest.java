package com.marianciuc.nexifly.integration.registry;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.marianciuc.nexifly.integration.config.IntegrationProperties;
import com.marianciuc.nexifly.integration.registry.adapter.Bir1RegonTransport;
import com.marianciuc.nexifly.integration.registry.adapter.LiveRegistryTransport;
import com.marianciuc.nexifly.integration.registry.adapter.RegistryAdapters;
import com.marianciuc.nexifly.integration.registry.adapter.RegistryTransports;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Contract tests of the LIVE adapters over HTTP against WireMock, with bodies in the shape the real registries answered
 * on 2026-12-14 (white list: new host wykazpodatnikowvat.mf.gov.pl; KRS; VIES; GUS BIR1 test environment). No real
 * network; the opt-in {@code liveTest} task (tag {@code live}) calls the real ones.
 */
class LiveRegistriesWireMockTest {

    private static final String NIP = "7740001454";
    private static final String NRB = "30102010260000140203550589";
    private static final String SVC = "/wsBIR/UslugaBIRzewnPubl.svc";
    private static final Clock CLOCK = RegistryFixtures.CLOCK;                       // 2026-11-26

    private static final String WL_SUBJECT = """
            {"result":{"subject":{"name":"ORLEN SPÓŁKA AKCYJNA","nip":"7740001454","statusVat":"Czynny",
              "regon":"610188201","pesel":null,"krs":"0000028860","residenceAddress":"CHEMIKÓW 7, 09-411 PŁOCK",
              "workingAddress":null,"representatives":[],"authorizedClerks":[],"partners":[],
              "registrationLegalDate":"1993-07-05","removalDate":null,
              "accountNumbers":["30102010260000140203550589","38124052821111001080047440"],"hasVirtualAccounts":false},
              "requestDateTime":"14-12-2026 04:00:36","requestId":"x"}}
            """;
    private static final String KRS_BODY = """
            {"odpis":{"rodzaj":"Aktualny",
              "naglowekA":{"rejestr":"RejP","numerKRS":"0000028860","stanZDnia":"09.10.2026","dataRejestracjiWKRS":"19.07.2001"},
              "dane":{"dzial1":{"danePodmiotu":{"formaPrawna":"SPÓŁKA AKCYJNA",
                                 "identyfikatory":{"regon":"61018820100000","nip":"7740001454"},"nazwa":"ORLEN SPÓŁKA AKCYJNA"},
                                "siedzibaIAdres":{"adres":{"ulica":"CHEMIKÓW","nrDomu":"7","miejscowosc":"PŁOCK",
                                                           "kodPocztowy":"09-411","kraj":"POLSKA"}}},
                      "dzial2":{"reprezentacja":{"nazwaOrganu":"ZARZĄD","sklad":[{"nazwisko":{"nazwiskoICzlon":"F*****"},
                                 "imiona":{"imie":"I*******"},"funkcjaWOrganie":"PREZES ZARZĄDU","czyZawieszona":false}]}}}}}
            """;
    private static final String VIES_VALID = """
            {"isValid":true,"requestDate":"2026-12-14T03:00:37.372Z","userError":"VALID","name":"ORLEN SPÓŁKA AKCYJNA",
             "address":"CHEMIKÓW 7\\n09-411 PŁOCK","vatNumber":"7740001454"}
            """;

    private WireMockServer wm;

    @BeforeEach
    void start() {
        wm = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        wm.start();
    }

    @AfterEach
    void stop() {
        wm.stop();
    }

    private String base() {
        return "http://127.0.0.1:" + wm.port();
    }

    private RegistryTransports transports(Map<String, String> urls, Bir1RegonTransport regon) {
        return RegistryFixtures.transports("LIVE", null, new LiveRegistryTransport(urls, Duration.ofSeconds(2), regon));
    }

    // ------------------------------------------------------------------------------------------ white list

    @Test
    void whiteListNewHostContract() {
        wm.stubFor(get(urlPathEqualTo("/api/search/nip/" + NIP)).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json;charset=utf-8").withBody(WL_SUBJECT)));
        var adapter = new RegistryAdapters.WhiteListAdapter(transports(Map.of("VAT_WHITELIST", base()), null),
                RegistryFixtures.JSON, CLOCK);

        RegistryRecord r = adapter.check(NIP, NRB).orElseThrow();

        wm.verify(1, getRequestedFor(urlEqualTo("/api/search/nip/" + NIP + "?date=2026-11-26")));
        assertThat(r.legalName()).isEqualTo("ORLEN SPÓŁKA AKCYJNA");
        assertThat(r.statusVat()).isEqualTo("Czynny");
        assertThat(r.regon()).isEqualTo("610188201");
        assertThat(r.krs()).isEqualTo("0000028860");
        assertThat(r.ibanAssigned()).isTrue();
        assertThat(r.address().postalCode()).isEqualTo("09-411");
        assertThat(r.active()).isTrue();
    }

    @Test
    void whiteListAsksTheBankAccountEndpointForAnIbanNotInTheList() {
        wm.stubFor(get(urlPathEqualTo("/api/search/nip/" + NIP)).willReturn(aResponse().withStatus(200).withBody(WL_SUBJECT)));
        wm.stubFor(get(urlPathEqualTo("/api/check/nip/" + NIP + "/bank-account/55102010260000150202932200"))
                .willReturn(aResponse().withStatus(200)
                        .withBody("{\"result\":{\"accountAssigned\":\"TAK\",\"requestId\":\"x\"}}")));
        wm.stubFor(get(urlPathEqualTo("/api/check/nip/" + NIP + "/bank-account/11102010260000150202932200"))
                .willReturn(aResponse().withStatus(200)
                        .withBody("{\"result\":{\"accountAssigned\":\"NIE\",\"requestId\":\"x\"}}")));
        var adapter = new RegistryAdapters.WhiteListAdapter(transports(Map.of("VAT_WHITELIST", base()), null),
                RegistryFixtures.JSON, CLOCK);

        assertThat(adapter.check(NIP, "PL55102010260000150202932200").orElseThrow().ibanAssigned()).isTrue();
        assertThat(adapter.check(NIP, "11102010260000150202932200").orElseThrow().ibanAssigned()).isFalse();
    }

    @Test
    void whiteListUnknownTaxpayerAndErrors() {
        wm.stubFor(get(urlPathEqualTo("/api/search/nip/1234563218")).willReturn(aResponse().withStatus(200)
                .withBody("{\"result\":{\"subject\":null,\"requestId\":\"x\"}}")));
        wm.stubFor(get(urlPathEqualTo("/api/search/nip/1111111111")).willReturn(aResponse().withStatus(400)
                .withBody("{\"code\":\"WL-112\",\"message\":\"Bad NIP\"}")));
        wm.stubFor(get(urlPathEqualTo("/api/search/nip/2222222222")).willReturn(aResponse().withStatus(500)));
        var adapter = new RegistryAdapters.WhiteListAdapter(transports(Map.of("VAT_WHITELIST", base()), null),
                RegistryFixtures.JSON, CLOCK);

        assertThat(adapter.check("1234563218", null)).isEmpty();           // 200 + subject null: not a VAT taxpayer
        assertThat(adapter.check("1111111111", null)).isEmpty();           // 400: WL-1xx
        assertThatThrownBy(() -> adapter.check("2222222222", null)).isInstanceOf(RegistryUnavailableException.class)
                .hasMessageContaining("500");
    }

    @Test
    void whiteListBaseUrlAcceptsTheDocumentedApiSuffixAndDefaultsToTheNewHost() {
        var defaults = new IntegrationProperties.Registries("LIVE", null, null, null, null, null, null, null);
        assertThat(defaults.liveUrls().get("VAT_WHITELIST")).isEqualTo("https://wykazpodatnikowvat.mf.gov.pl");
        var withApi = new IntegrationProperties.Registries("LIVE", null, null, null, null, null,
                Map.of("VAT_WHITELIST", "https://wykazpodatnikowvat-test.mf.gov.pl/api/"), null);
        assertThat(withApi.liveUrls().get("VAT_WHITELIST")).isEqualTo("https://wykazpodatnikowvat-test.mf.gov.pl");
    }

    // ------------------------------------------------------------------------------------------ KRS, VIES

    @Test
    void krsContract() {
        wm.stubFor(get(urlEqualTo("/api/krs/OdpisAktualny/0000028860?rejestr=P&format=json")).willReturn(aResponse()
                .withStatus(200).withHeader("Content-Type", "application/json").withBody(KRS_BODY)));
        wm.stubFor(get(urlPathEqualTo("/api/krs/OdpisAktualny/0000000001")).willReturn(aResponse().withStatus(404)));
        var adapter = new RegistryAdapters.KrsAdapter(transports(Map.of("KRS", base()), null), RegistryFixtures.JSON, CLOCK);

        RegistryRecord r = adapter.extract("0000028860").orElseThrow();

        assertThat(r.legalName()).isEqualTo("ORLEN SPÓŁKA AKCYJNA");
        assertThat(r.legalForm()).isEqualTo("S.A.");
        assertThat(r.regon()).isEqualTo("610188201");
        assertThat(r.startDate()).isEqualTo(LocalDate.of(2001, 7, 19));
        assertThat(r.address().street()).isEqualTo("Chemików 7");
        assertThat(r.representatives()).hasSize(1);
        assertThat(adapter.extract("0000000001")).isEmpty();
    }

    @Test
    void viesContract() {
        wm.stubFor(get(urlEqualTo("/taxation_customs/vies/rest-api/ms/PL/vat/" + NIP)).willReturn(aResponse()
                .withStatus(200).withHeader("Content-Type", "application/json").withBody(VIES_VALID)));
        wm.stubFor(get(urlEqualTo("/taxation_customs/vies/rest-api/ms/PL/vat/1234563218")).willReturn(aResponse()
                .withStatus(200).withBody("{\"isValid\":false,\"userError\":\"INVALID\",\"name\":\"---\"}")));
        wm.stubFor(get(urlEqualTo("/taxation_customs/vies/rest-api/ms/PL/vat/2222222222")).willReturn(aResponse()
                .withStatus(200).withBody("{\"isValid\":false,\"userError\":\"MS_UNAVAILABLE\"}")));
        var adapter = new RegistryAdapters.ViesAdapter(transports(Map.of("VIES", base()), null), RegistryFixtures.JSON, CLOCK);

        RegistryRecord ok = adapter.check(NIP).orElseThrow();
        assertThat(ok.vatEuValid()).isTrue();
        assertThat(ok.legalName()).isEqualTo("ORLEN SPÓŁKA AKCYJNA");
        RegistryRecord invalid = adapter.check("1234563218").orElseThrow();
        assertThat(invalid.vatEuValid()).isFalse();
        assertThat(invalid.legalName()).isNull();
        assertThatThrownBy(() -> adapter.check("2222222222")).isInstanceOf(RegistryUnavailableException.class)
                .hasMessageContaining("MS_UNAVAILABLE");
    }

    // ------------------------------------------------------------------------------------------ GUS BIR1 (SOAP)

    private static String fixture(String name) {
        try (InputStream in = LiveRegistriesWireMockTest.class.getResourceAsStream("/bir1/" + name + ".txt")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private void soap(String action, String report, String body) {
        String pattern = "(?s).*<wsa:Action>[^<]*/" + action + "</wsa:Action>.*"
                + (report == null ? "" : "<ns:pNazwaRaportu>" + report + "</ns:pNazwaRaportu>.*");
        wm.stubFor(post(urlEqualTo(SVC)).withRequestBody(matching(pattern)).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "multipart/related; type=\"application/xop+xml\"").withBody(body)));
    }

    @Test
    void regonBir1TestServerContract() {
        soap("Zaloguj", null, fixture("zaloguj"));
        soap("DaneSzukajPodmioty", null, fixture("search-orlen"));
        soap("DanePobierzPelnyRaport", "BIR11OsPrawna", fixture("report-orlen"));
        soap("DanePobierzPelnyRaport", "BIR11OsPrawnaPkd", fixture("pkd-orlen"));
        soap("Wyloguj", null, "<s:Envelope xmlns:s=\"http://www.w3.org/2003/05/soap-envelope\"><s:Body>"
                + "<WylogujResponse xmlns=\"http://CIS/BIR/PUBL/2014/07\"><WylogujResult>true</WylogujResult>"
                + "</WylogujResponse></s:Body></s:Envelope>");
        Bir1RegonTransport bir1 = new Bir1RegonTransport(base() + SVC, "abcde12345abcde12345", Duration.ofSeconds(2),
                Duration.ofMinutes(50), CLOCK, RegistryFixtures.JSON);
        RegistryTransports t = new RegistryTransports(
                new IntegrationProperties.Registries("LIVE", null, Duration.ofSeconds(2), null, null, null,
                        Map.of("REGON", base() + SVC), "abcde12345abcde12345"),
                null, new LiveRegistryTransport(Map.of(), Duration.ofSeconds(2), bir1));
        assertThat(t.mode(RegistryName.REGON)).isEqualTo("LIVE");
        var adapter = new RegistryAdapters.RegonAdapter(t, RegistryFixtures.JSON, CLOCK);

        RegistryRecord r = adapter.find(NIP).orElseThrow();

        assertThat(r.regon()).isEqualTo("610188201");
        assertThat(r.krs()).isEqualTo("0000028860");
        assertThat(r.legalName()).contains("ORLEN");
        assertThat(r.address().postalCode()).isEqualTo("09-411");
        assertThat(r.active()).isTrue();
        t.close();
        wm.verify(1, postedAction("Zaloguj"));
        wm.verify(1, postedAction("Wyloguj"));
    }

    private static com.github.tomakehurst.wiremock.matching.RequestPatternBuilder postedAction(String action) {
        return com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor(urlEqualTo(SVC))
                .withRequestBody(matching("(?s).*<wsa:Action>[^<]*/" + action + "</wsa:Action>.*"));
    }

    @Test
    void regonWithoutAKeyStaysMockAndLiveTransportRefusesIt() {
        var t = transports(Map.of(), null);
        assertThat(t.mode(RegistryName.REGON)).isEqualTo("MOCK");          // dropped from live-registries without a key
        assertThatThrownBy(() -> new LiveRegistryTransport(Map.of(), Duration.ofSeconds(1))
                .get(RegistryName.REGON, "/bir/regon/" + NIP)).isInstanceOf(RegistryUnavailableException.class);
    }
}
