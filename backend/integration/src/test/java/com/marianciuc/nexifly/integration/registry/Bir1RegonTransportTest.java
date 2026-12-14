package com.marianciuc.nexifly.integration.registry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.marianciuc.nexifly.integration.config.IntegrationProperties;
import com.marianciuc.nexifly.integration.registry.adapter.Bir1RegonTransport;
import com.marianciuc.nexifly.integration.registry.adapter.LiveRegistryTransport;
import com.marianciuc.nexifly.integration.registry.adapter.RegistryAdapters;
import com.marianciuc.nexifly.integration.registry.adapter.RegistryTransports;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * GUS BIR1 LIVE transport over real HTTP against a local SOAP stub that replays answers recorded from the GUS test
 * environment (wyszukiwarkaregontest.stat.gov.pl, public test key, anonymised data; ORLEN S.A. NIP 7740001454).
 * The sole-trader answers are synthetic (no real person's NIP used), in the same report format.
 */
class Bir1RegonTransportTest {

    private static final String SVC = "/wsBIR/UslugaBIRzewnPubl.svc";
    private static final Pattern ACTION = Pattern.compile("<wsa:Action>[^<]*/(\\w+)</wsa:Action>");
    private static final Pattern REPORT = Pattern.compile("<ns:pNazwaRaportu>(\\w+)</ns:pNazwaRaportu>");

    private HttpServer server;
    private final List<String> calls = new CopyOnWriteArrayList<>();
    private final List<String> sids = new CopyOnWriteArrayList<>();
    private final Map<String, Deque<String>> answers = new ConcurrentHashMap<>();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-28T10:00:00Z"));

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(SVC, this::handle);
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private void handle(HttpExchange ex) throws IOException {
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Matcher a = ACTION.matcher(body);
        String action = a.find() ? a.group(1) : "?";
        Matcher r = REPORT.matcher(body);
        String key = r.find() ? action + ":" + r.group(1) : action;
        calls.add(key);
        if (ex.getRequestHeaders().getFirst("sid") != null) {
            sids.add(ex.getRequestHeaders().getFirst("sid"));
        }
        Deque<String> q = answers.get(key);
        String answer = q == null || q.isEmpty() ? null : q.size() > 1 ? q.poll() : q.peek();
        if (answer == null && "Wyloguj".equals(action)) {
            answer = envelope("Wyloguj", "true");
        }
        int status = answer == null ? 500 : answer.startsWith("HTTP ") ? Integer.parseInt(answer.substring(5)) : 200;
        byte[] bytes = (status == 200 ? answer : "fault").getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "multipart/related; type=\"application/xop+xml\"");
        ex.sendResponseHeaders(status, bytes.length);
        ex.getResponseBody().write(bytes);
        ex.close();
    }

    private void answer(String key, String... bodies) {
        answers.put(key, new ArrayDeque<>(List.of(bodies)));
    }

    private static String fixture(String name) {
        try (InputStream in = Bir1RegonTransportTest.class.getResourceAsStream("/bir1/" + name + ".txt")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A plain SOAP answer (no MTOM framing) carrying {@code result} escaped, as BIR1 does. */
    private static String envelope(String action, String result) {
        String escaped = result.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        return "<s:Envelope xmlns:s=\"http://www.w3.org/2003/05/soap-envelope\"><s:Body><" + action
                + "Response xmlns=\"http://CIS/BIR/PUBL/2014/07\"><" + action + "Result>" + escaped + "</" + action
                + "Result></" + action + "Response></s:Body></s:Envelope>";
    }

    private void recordedOrlen() {
        answer("Zaloguj", fixture("zaloguj"));
        answer("DaneSzukajPodmioty", fixture("search-orlen"));
        answer("DanePobierzPelnyRaport:BIR11OsPrawna", fixture("report-orlen"));
        answer("DanePobierzPelnyRaport:BIR11OsPrawnaPkd", fixture("pkd-orlen"));
    }

    private Bir1RegonTransport bir1() {
        return new Bir1RegonTransport("http://127.0.0.1:" + server.getAddress().getPort() + SVC, "abcde12345abcde12345",
                Duration.ofSeconds(2), Duration.ofMinutes(50), clock, RegistryFixtures.JSON);
    }

    private RegistryAdapters.RegonAdapter adapter(Bir1RegonTransport bir1) {
        RegistryTransports t = new RegistryTransports(
                new IntegrationProperties.Registries("LIVE", null, Duration.ofSeconds(2), null, null, null,
                        Map.of("REGON", "http://127.0.0.1"), "k"),
                null, new LiveRegistryTransport(Map.of(), Duration.ofSeconds(2), bir1));
        assertThat(t.mode(RegistryName.REGON)).isEqualTo("LIVE");
        return new RegistryAdapters.RegonAdapter(t, RegistryFixtures.JSON, RegistryFixtures.CLOCK);
    }

    @Test
    void legalEntityFromTheRecordedTestEnvironment() {
        recordedOrlen();

        RegistryRecord r = adapter(bir1()).find("7740001454").orElseThrow();

        assertThat(r.legalName()).isEqualTo("POLSKI KONCERN NAFTOWY ORLEN SPÓŁKA AKCYJNA");
        assertThat(r.regon()).isEqualTo("610188201");
        assertThat(r.krs()).isEqualTo("0000028860");
        assertThat(r.pkd()).isEqualTo("19.20.Z");
        assertThat(r.startDate()).isEqualTo(LocalDate.of(1993, 7, 1));
        assertThat(r.endDate()).isNull();
        assertThat(r.active()).isTrue();
        assertThat(r.legalForm()).isEqualTo("S.A.");
        assertThat(r.entityType()).isEqualTo("P");
        assertThat(r.address().street()).isEqualTo("ul. Test-Wilcza 7");
        assertThat(r.address().postalCode()).isEqualTo("09-411");
        assertThat(r.address().city()).isEqualTo("Płock");
        assertThat(calls).containsExactly("Zaloguj", "DaneSzukajPodmioty", "DanePobierzPelnyRaport:BIR11OsPrawna",
                "DanePobierzPelnyRaport:BIR11OsPrawnaPkd");
        assertThat(sids).hasSize(3).doesNotContainNull().containsOnly(sids.getFirst());
    }

    @Test
    void sessionIsReusedUntilItsTtlThenRenewedAndTheOldOneLoggedOut() {
        recordedOrlen();
        answer("Zaloguj", envelope("Zaloguj", "sid-one"), envelope("Zaloguj", "sid-two"));
        var adapter = adapter(bir1());

        adapter.find("7740001454");
        adapter.find("7740001454");
        assertThat(calls.stream().filter("Zaloguj"::equals)).hasSize(1);

        clock.advance(Duration.ofMinutes(51));
        adapter.find("7740001454");

        assertThat(calls.stream().filter("Zaloguj"::equals)).hasSize(2);
        assertThat(calls).contains("Wyloguj");
        assertThat(sids.getLast()).isEqualTo("sid-two");
    }

    @Test
    void notFoundIsErrorCode4() {
        answer("Zaloguj", fixture("zaloguj"));
        answer("DaneSzukajPodmioty", fixture("search-notfound"));

        assertThat(adapter(bir1()).find("1234563218")).isEmpty();
    }

    @Test
    void anExpiredSessionIsRenewedOnceAndTheSearchRetried() {
        recordedOrlen();
        answer("DaneSzukajPodmioty", fixture("search-badsid"), fixture("search-orlen"));

        RegistryRecord r = adapter(bir1()).find("7740001454").orElseThrow();

        assertThat(r.regon()).isEqualTo("610188201");
        assertThat(calls.stream().filter("Zaloguj"::equals)).hasSize(2);
    }

    @Test
    void aSessionThatStaysInvalidIsUnavailable() {
        recordedOrlen();
        answer("DaneSzukajPodmioty", fixture("search-badsid"));

        assertThatThrownBy(() -> adapter(bir1()).find("7740001454"))
                .isInstanceOf(RegistryUnavailableException.class).hasMessageContaining("session refused");
    }

    @Test
    void aRefusedKeyAndServerErrorsAreUnavailable() {
        answer("Zaloguj", fixture("zaloguj-badkey"));
        assertThatThrownBy(() -> adapter(bir1()).find("7740001454"))
                .isInstanceOf(RegistryUnavailableException.class).hasMessageContaining("login refused");

        answer("Zaloguj", "HTTP 503");
        assertThatThrownBy(() -> adapter(bir1()).find("7740001454"))
                .isInstanceOf(RegistryUnavailableException.class).hasMessageContaining("HTTP 503");

        answer("Zaloguj", "not soap at all");
        assertThatThrownBy(() -> adapter(bir1()).find("7740001454"))
                .isInstanceOf(RegistryUnavailableException.class).hasMessageContaining("no SOAP envelope");
    }

    @Test
    void aFailingReportLeavesItsFieldsEmptyButKeepsTheSearchData() {
        answer("Zaloguj", fixture("zaloguj"));
        answer("DaneSzukajPodmioty", fixture("search-orlen"));
        answer("DanePobierzPelnyRaport:BIR11OsPrawna", "HTTP 500");
        answer("DanePobierzPelnyRaport:BIR11OsPrawnaPkd", envelope("DanePobierzPelnyRaport",
                "<root><dane><ErrorCode>4</ErrorCode></dane></root>"));

        RegistryRecord r = adapter(bir1()).find("7740001454").orElseThrow();

        assertThat(r.legalName()).isEqualTo("POLSKI KONCERN NAFTOWY ORLEN SPÓŁKA AKCYJNA");
        assertThat(r.krs()).isNull();
        assertThat(r.pkd()).isNull();
        assertThat(r.active()).isTrue();
    }

    @Test
    void soleTraderUsesTheActivityReportOfItsSilo() {
        answer("Zaloguj", fixture("zaloguj"));
        answer("DaneSzukajPodmioty", envelope("DaneSzukajPodmioty", """
                <root><dane><Regon>000000001</Regon><Nip>1111111166</Nip><Nazwa>TEST HANDEL JAN TESTOWY</Nazwa>
                <Miejscowosc>Wola Testowa</Miejscowosc><KodPocztowy>00-001</KodPocztowy><Ulica/>
                <NrNieruchomosci>12</NrNieruchomosci><NrLokalu/><Typ>F</Typ><SilosID>1</SilosID>
                <DataZakonczeniaDzialalnosci/></dane></root>"""));
        answer("DanePobierzPelnyRaport:BIR11OsFizycznaDzialalnoscCeidg", envelope("DanePobierzPelnyRaport", """
                <root><dane><fiz_regon9>000000001</fiz_regon9><fiz_nazwa>TEST HANDEL JAN TESTOWY</fiz_nazwa>
                <fiz_dataRozpoczeciaDzialalnosci>2019-03-01</fiz_dataRozpoczeciaDzialalnosci>
                <fiz_dataZakonczeniaDzialalnosci>2025-12-31</fiz_dataZakonczeniaDzialalnosci></dane></root>"""));
        answer("DanePobierzPelnyRaport:BIR11OsFizycznaPkd", envelope("DanePobierzPelnyRaport", """
                <root><dane><fiz_pkd_Kod>4711Z</fiz_pkd_Kod><fiz_pkd_Przewazajace>0</fiz_pkd_Przewazajace></dane>
                <dane><fiz_pkd_Kod>4690Z</fiz_pkd_Kod><fiz_pkd_Przewazajace>1</fiz_pkd_Przewazajace></dane></root>"""));

        RegistryRecord r = adapter(bir1()).find("1111111166").orElseThrow();

        assertThat(r.entityType()).isEqualTo("F");
        assertThat(r.legalForm()).isEqualTo("JDG");
        assertThat(r.address().street()).isEqualTo("Wola Testowa 12");
        assertThat(r.startDate()).isEqualTo(LocalDate.of(2019, 3, 1));
        assertThat(r.endDate()).isEqualTo(LocalDate.of(2025, 12, 31));
        assertThat(r.active()).isFalse();
        assertThat(r.pkd()).isEqualTo("46.90.Z");
    }

    @Test
    void closeLogsOutAndOnlyTheRegonPathIsServed() {
        recordedOrlen();
        Bir1RegonTransport bir1 = bir1();
        adapter(bir1).find("7740001454");

        bir1.close();

        assertThat(calls.getLast()).isEqualTo("Wyloguj");
        assertThatThrownBy(() -> bir1.get(RegistryName.REGON, "/bir/regon/../x"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bir1.get(RegistryName.KRS, "/bir/regon/7740001454"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Bir1RegonTransport("http://x", " ", Duration.ofSeconds(1), Duration.ofMinutes(1),
                clock, RegistryFixtures.JSON)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void regonGoesLiveOnlyWithAKeyAndAUrl() {
        var noKey = new IntegrationProperties.Registries("LIVE", null, null, null, null, null, null, null);
        assertThat(noKey.liveRegistries()).containsExactly("VAT_WHITELIST", "KRS", "VIES");
        assertThat(noKey.regonLive()).isFalse();

        var noUrl = new IntegrationProperties.Registries("LIVE", null, null, null, null, null, Map.of("REGON", ""), "k");
        assertThat(noUrl.regonLive()).isFalse();

        var keyed = new IntegrationProperties.Registries("LIVE", null, null, null, null, null,
                Map.of("REGON", "https://wyszukiwarkaregontest.stat.gov.pl/wsBIR/UslugaBIRzewnPubl.svc"), "k");
        assertThat(keyed.liveRegistries()).contains("REGON");
        assertThat(keyed.regonLive()).isTrue();

        var noBir1 = new LiveRegistryTransport(Map.of(), Duration.ofSeconds(1));
        assertThatThrownBy(() -> noBir1.get(RegistryName.REGON, "/bir/regon/7740001454"))
                .isInstanceOf(RegistryUnavailableException.class).hasMessageContaining("no BIR1 key");
    }

    @Test
    void localProfileBindsTheGusTestEnvironmentAndDefaultProfileHasNoKey() throws IOException {
        var loader = new org.springframework.boot.env.YamlPropertySourceLoader();
        var base = loader.load("base", new org.springframework.core.io.ClassPathResource("application.yaml"));
        var local = loader.load("local", new org.springframework.core.io.ClassPathResource("application-local.yaml"));
        var env = new org.springframework.core.env.StandardEnvironment();
        base.forEach(ps -> env.getPropertySources().addLast(ps));
        assertThat(bind(env).regonLive()).isFalse();

        local.forEach(ps -> env.getPropertySources().addAfter("systemEnvironment", ps));
        IntegrationProperties.Registries cfg = bind(env);

        assertThat(cfg.regonLive()).isTrue();
        assertThat(cfg.regonKey()).isEqualTo("abcde12345abcde12345");
        assertThat(cfg.liveUrls()).containsEntry("REGON",
                "https://wyszukiwarkaregontest.stat.gov.pl/wsBIR/UslugaBIRzewnPubl.svc").containsKey("KRS");
        assertThat(cfg.liveRegistries()).containsExactly("VAT_WHITELIST", "KRS", "VIES", "REGON");
        assertThat(cfg.mode()).isEqualTo("MOCK");
    }

    private static IntegrationProperties.Registries bind(org.springframework.core.env.ConfigurableEnvironment env) {
        return org.springframework.boot.context.properties.bind.Binder.get(env)
                .bind("nexlify.integration", IntegrationProperties.class).get().registries();
    }

    private static final class MutableClock extends Clock {
        private volatile Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
