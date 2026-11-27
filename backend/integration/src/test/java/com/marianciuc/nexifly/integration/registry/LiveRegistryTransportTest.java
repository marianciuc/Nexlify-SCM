package com.marianciuc.nexifly.integration.registry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import com.marianciuc.nexifly.integration.registry.adapter.LiveRegistryTransport;
import com.marianciuc.nexifly.integration.registry.adapter.RegistryAdapters;
import com.marianciuc.nexifly.integration.registry.adapter.RegistryTransports;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** LIVE path over real HTTP (a local stub server stands in for wl-api.mf.gov.pl): same parser, allow-listed host. */
class LiveRegistryTransportTest {

    private HttpServer server;
    private final AtomicReference<String> lastPath = new AtomicReference<>();

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/search/nip/", ex -> {
            lastPath.set(ex.getRequestURI().toString());
            byte[] body;
            try (InputStream in = getClass().getResourceAsStream("/registry-mocks/vat-whitelist.json")) {
                String all = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                // pick the Agro-Pol subject out of the stub file: the LIVE parser sees the registry's own format
                var root = RegistryFixtures.JSON.readTree(all);
                var agro = java.util.stream.StreamSupport.stream(root.path("mappings").spliterator(), false)
                        .filter(m -> m.path("request").path("urlPath").asString().endsWith(RegistryFixtures.AGROPOL))
                        .findFirst().orElseThrow().path("response").path("jsonBody");
                body = RegistryFixtures.JSON.writeValueAsString(agro).replace("{{now offset='-12 years' format='yyyy-MM-dd'}}",
                        "2014-11-26").getBytes(StandardCharsets.UTF_8);
            }
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void whiteListAdapterParsesTheLiveAnswer() {
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        LiveRegistryTransport live = new LiveRegistryTransport(Map.of("VAT_WHITELIST", base), Duration.ofSeconds(2));
        RegistryTransports t = RegistryFixtures.transports("LIVE", null, live);
        var adapter = new RegistryAdapters.WhiteListAdapter(t, RegistryFixtures.JSON, RegistryFixtures.CLOCK);

        RegistryRecord r = adapter.check(RegistryFixtures.AGROPOL, RegistryFixtures.AGROPOL_IBAN).orElseThrow();

        assertThat(lastPath.get()).isEqualTo("/api/search/nip/7122903451?date=2026-11-26");
        assertThat(r.statusVat()).isEqualTo("Czynny");
        assertThat(r.ibanAssigned()).isTrue();
        assertThat(r.address().street()).isEqualTo("ul. Rolnicza 7");
        assertThat(r.address().city()).isEqualTo("Szczecin");
        assertThat(t.mode(RegistryName.VAT_WHITELIST)).isEqualTo("LIVE");
    }

    @Test
    void registriesWithoutAConfiguredUrlAndForeignHostsAreRefused() {
        LiveRegistryTransport live = new LiveRegistryTransport(Map.of("VAT_WHITELIST", "http://127.0.0.1:1"),
                Duration.ofSeconds(1));
        assertThatThrownBy(() -> live.get(RegistryName.REGON, "/bir/regon/7122903451"))
                .isInstanceOf(RegistryUnavailableException.class).hasMessageContaining("not configured");
        assertThatThrownBy(() -> live.get(RegistryName.VAT_WHITELIST, "//evil.example/x"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
