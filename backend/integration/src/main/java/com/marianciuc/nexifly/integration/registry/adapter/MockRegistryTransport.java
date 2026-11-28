package com.marianciuc.nexifly.integration.registry.adapter;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.marianciuc.nexifly.integration.registry.RegistryName;
import com.marianciuc.nexifly.integration.registry.RegistryUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * MOCK mode of the registry adapters (stand default, ADR-030 / OQ-9). Serves stubs in the WireMock mappings format
 * ({@code request.method/urlPath/queryParameters.equalTo}, {@code response.status/jsonBody/fixedDelayMilliseconds},
 * {@code {{now offset='-8 months' format='yyyy-MM-dd'}}} templating) from {@code classpath:registry-mocks/*.json},
 * overridable by files in {@code nexlify.integration.registries.mock-fixtures-dir} (re-read when they change, so the
 * monitoring demo can flip a fixture). The same files can be mounted into a real WireMock container.
 *
 * <p>Requests no stub matches are synthesized for unknown NIPs (note 24 §5.5): a clean active company, except
 * NIP {@code …13} (IBAN not on the white list), {@code …99} (white list times out), {@code …77} (VIES invalid),
 * {@code …66} / {@code …68} (sole trader, CEIDG AKTYWNY / ZAWIESZONY), IBAN {@code …0000} (not on the list).
 * Identifiers that some stub knows are never synthesized (404 instead), so fixtures stay authoritative.
 */
public class MockRegistryTransport implements RegistryTransport {

    private static final Logger log = LoggerFactory.getLogger(MockRegistryTransport.class);
    private static final Pattern TEMPLATE = Pattern.compile(
            "\\{\\{now(?:\\s+offset='([+-]?\\d+)\\s+(\\w+)')?(?:\\s+format='([^']+)')?\\s*}}");
    private static final Pattern ID = Pattern.compile("\\d{10}");

    private final JsonMapper json;
    private final Clock clock;
    private final Path overrideDir;
    private final List<Stub> classpathStubs;
    private volatile List<Stub> overrideStubs = List.of();
    private volatile long overrideStamp = -1;

    public MockRegistryTransport(JsonMapper json, Clock clock, String overrideDir) {
        this.json = json;
        this.clock = clock;
        this.overrideDir = overrideDir == null ? null : Path.of(overrideDir);
        this.classpathStubs = loadClasspath();
        log.info("Registry MOCK: {} classpath stubs{}", classpathStubs.size(),
                overrideDir == null ? "" : ", overrides from " + overrideDir);
    }

    @Override
    public Reply get(RegistryName registry, String pathAndQuery) {
        URI uri = URI.create(pathAndQuery);
        String path = uri.getPath();
        Map<String, String> query = query(uri.getRawQuery());
        List<Stub> stubs = stubs();
        for (Stub s : stubs) {
            if (s.matches(path, query)) {
                delay(s.delayMs());
                return new Reply(s.status(), render(s.body()));
            }
        }
        return synthesize(path, query, stubs);
    }

    // ------------------------------------------------------------------------------------------ stubs

    private record Stub(String urlPath, Map<String, String> queryEquals, int status, String body, long delayMs,
                        Set<String> ids) {
        boolean matches(String path, Map<String, String> query) {
            if (!urlPath.equals(path)) {
                return false;
            }
            for (Map.Entry<String, String> e : queryEquals.entrySet()) {
                if (!e.getValue().equals(query.get(e.getKey()))) {
                    return false;
                }
            }
            return true;
        }
    }

    private List<Stub> stubs() {
        if (overrideDir == null) {
            return classpathStubs;
        }
        long stamp = stamp();
        if (stamp != overrideStamp) {
            synchronized (this) {
                if (stamp != overrideStamp) {
                    overrideStubs = loadDir();
                    overrideStamp = stamp;
                    log.info("Registry MOCK: reloaded {} override stubs from {}", overrideStubs.size(), overrideDir);
                }
            }
        }
        List<Stub> all = new ArrayList<>(overrideStubs);
        all.addAll(classpathStubs);
        return all;
    }

    private long stamp() {
        if (!Files.isDirectory(overrideDir)) {
            return 0;
        }
        try (Stream<Path> files = Files.list(overrideDir)) {
            return files.filter(p -> p.toString().endsWith(".json")).mapToLong(p -> {
                try {
                    return Files.getLastModifiedTime(p).toMillis() + p.toString().hashCode();
                } catch (IOException e) {
                    return 0;
                }
            }).sum();
        } catch (IOException e) {
            return 0;
        }
    }

    private List<Stub> loadClasspath() {
        List<Stub> out = new ArrayList<>();
        try {
            for (Resource r : new PathMatchingResourcePatternResolver().getResources("classpath*:registry-mocks/*.json")) {
                try (InputStream in = r.getInputStream()) {
                    out.addAll(parse(new String(in.readAllBytes(), StandardCharsets.UTF_8)));
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("Cannot load registry mock stubs", e);
        }
        return List.copyOf(out);
    }

    private List<Stub> loadDir() {
        if (!Files.isDirectory(overrideDir)) {
            return List.of();
        }
        List<Stub> out = new ArrayList<>();
        try (Stream<Path> files = Files.list(overrideDir)) {
            for (Path p : files.filter(f -> f.toString().endsWith(".json")).sorted().toList()) {
                out.addAll(parse(Files.readString(p)));
            }
        } catch (IOException | RuntimeException e) {
            log.warn("Registry MOCK: cannot read overrides in {}: {}", overrideDir, e.toString());
        }
        return List.copyOf(out);
    }

    List<Stub> parse(String content) {
        JsonNode root = json.readTree(content);
        JsonNode mappings = root.has("mappings") ? root.get("mappings") : root;
        List<Stub> out = new ArrayList<>();
        for (JsonNode m : mappings.isArray() ? mappings : List.of(mappings)) {
            JsonNode req = m.path("request");
            JsonNode res = m.path("response");
            Map<String, String> q = new LinkedHashMap<>();
            req.path("queryParameters").properties().forEach(e -> q.put(e.getKey(), e.getValue().path("equalTo").asString()));
            String body = res.has("jsonBody") ? json.writeValueAsString(res.get("jsonBody")) : res.path("body").asString("");
            String urlPath = req.path("urlPath").asString(req.path("url").asString(""));
            Set<String> ids = new HashSet<>();
            Matcher idm = ID.matcher(urlPath + " " + String.join(" ", q.values()));
            while (idm.find()) {
                ids.add(idm.group());
            }
            out.add(new Stub(urlPath, Map.copyOf(q), res.path("status").asInt(200), body,
                    res.path("fixedDelayMilliseconds").asLong(0), Set.copyOf(ids)));
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------ templating

    String render(String body) {
        Matcher m = TEMPLATE.matcher(body);
        StringBuilder sb = new StringBuilder();
        LocalDateTime now = LocalDateTime.now(clock);
        while (m.find()) {
            LocalDateTime t = now;
            if (m.group(1) != null) {
                long n = Long.parseLong(m.group(1));
                t = switch (m.group(2).toLowerCase()) {
                    case "year", "years" -> now.plusYears(n);
                    case "month", "months" -> now.plusMonths(n);
                    case "week", "weeks" -> now.plusWeeks(n);
                    case "day", "days" -> now.plusDays(n);
                    case "hour", "hours" -> now.plusHours(n);
                    default -> throw new IllegalArgumentException("Unsupported offset unit " + m.group(2));
                };
            }
            String format = m.group(3) == null ? "yyyy-MM-dd'T'HH:mm:ss" : m.group(3);
            m.appendReplacement(sb, Matcher.quoteReplacement(t.format(DateTimeFormatter.ofPattern(format))));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    // ------------------------------------------------------------------------------------------ synthesized answers

    private Reply synthesize(String path, Map<String, String> query, List<Stub> stubs) {
        Set<String> known = new HashSet<>();
        stubs.forEach(s -> known.addAll(s.ids()));
        Matcher m;
        if ((m = Pattern.compile("^/api/search/nip/(\\d{10})$").matcher(path)).matches()) {
            String nip = m.group(1);
            if (known.contains(nip)) {
                return notFound();
            }
            if (nip.endsWith("99")) {
                delay(Long.MAX_VALUE / 4);
            }
            ObjectNode subject = json.createObjectNode();
            subject.put("name", syntheticName(nip).toUpperCase());
            subject.put("nip", nip);
            subject.put("statusVat", "Czynny");
            subject.put("regon", "14" + nip.substring(0, 7));
            if (!soleTrader(nip)) {
                subject.put("krs", syntheticKrs(nip));
            }
            subject.put("workingAddress", "UL. TESTOWA 1, 00-950 WARSZAWA");
            subject.put("registrationLegalDate", LocalDate.now(clock).minusYears(3).toString());
            subject.putArray("accountNumbers");
            ObjectNode root = json.createObjectNode();
            root.putObject("result").set("subject", subject);
            return ok(root);
        }
        if ((m = Pattern.compile("^/api/check/nip/(\\d{10})/bank-account/(\\d{26})$").matcher(path)).matches()) {
            String nip = m.group(1);
            boolean assigned = !known.contains(nip) && !nip.endsWith("13") && !m.group(2).endsWith("0000");
            ObjectNode root = json.createObjectNode();
            root.putObject("result").put("accountAssigned", assigned ? "TAK" : "NIE");
            return ok(root);
        }
        if ((m = Pattern.compile("^/bir/regon/(\\d{10})$").matcher(path)).matches()) {
            String nip = m.group(1);
            if (known.contains(nip)) {
                return notFound();
            }
            ObjectNode r = json.createObjectNode();
            r.put("regon", "14" + nip.substring(0, 7));
            r.put("nip", nip);
            r.put("nazwa", syntheticName(nip));
            r.put("ulica", "ul. Testowa 1");
            r.put("kodPocztowy", "00-950");
            r.put("miejscowosc", "Warszawa");
            r.put("pkdPrzewazajace", "46.90.Z");
            r.put("dataRozpoczeciaDzialalnosci", LocalDate.now(clock).minusYears(3).toString());
            r.putNull("dataZakonczeniaDzialalnosci");
            r.put("formaPrawna", soleTrader(nip) ? "JDG" : "sp. z o.o.");
            r.put("typ", soleTrader(nip) ? "F" : "P");
            if (!soleTrader(nip)) {
                r.put("krs", syntheticKrs(nip));
            }
            return ok(r);
        }
        if ((m = Pattern.compile("^/api/krs/OdpisAktualny/(\\d{10})$").matcher(path)).matches()) {
            String krs = m.group(1);
            if (known.contains(krs) || !krs.startsWith("00009")) {
                return notFound();
            }
            ObjectNode root = json.createObjectNode();
            ObjectNode odpis = root.putObject("odpis");
            odpis.put("rodzaj", "Aktualny");
            odpis.putObject("naglowekA").put("numerKRS", krs);
            ObjectNode dane = odpis.putObject("dane");
            ObjectNode dzial1 = dane.putObject("dzial1");
            dzial1.putObject("danePodmiotu").put("formaPrawna", "SPÓŁKA Z OGRANICZONĄ ODPOWIEDZIALNOŚCIĄ")
                    .put("nazwa", "FIRMA " + krs);
            dane.putObject("dzial2").putObject("reprezentacja").putArray("sklad");
            dane.putObject("dzial6");
            return ok(root);
        }
        if ("/api/ceidg/v3/firmy".equals(path) && query.get("nip") != null && ID.matcher(query.get("nip")).matches()) {
            String nip = query.get("nip");
            if (known.contains(nip) || !soleTrader(nip)) {
                return new Reply(204, "");
            }
            ObjectNode root = json.createObjectNode();
            ObjectNode f = root.putArray("firmy").addObject();
            f.put("nazwa", syntheticName(nip));
            f.put("status", nip.endsWith("68") ? "ZAWIESZONY" : "AKTYWNY");
            f.put("dataRozpoczecia", LocalDate.now(clock).minusYears(3).toString());
            f.putObject("wlasciciel").put("imie", "Jan").put("nazwisko", "Kowalski").put("nip", nip);
            f.putObject("adresDzialalnosci").put("ulica", "ul. Testowa").put("budynek", "1").put("kod", "00-950")
                    .put("miasto", "Warszawa");
            return ok(root);
        }
        if ((m = Pattern.compile("^/taxation_customs/vies/rest-api/ms/PL/vat/(\\d{10})$").matcher(path)).matches()) {
            String nip = m.group(1);
            if (known.contains(nip)) {
                return notFound();
            }
            ObjectNode r = json.createObjectNode();
            boolean valid = !nip.endsWith("77");
            r.put("isValid", valid);
            r.put("userError", valid ? "VALID" : "INVALID");
            r.put("vatNumber", nip);
            r.put("name", valid ? syntheticName(nip).toUpperCase() : "---");
            return ok(r);
        }
        return notFound();
    }

    private static boolean soleTrader(String nip) {
        return nip.endsWith("66") || nip.endsWith("68");
    }

    private static String syntheticName(String nip) {
        return soleTrader(nip) ? "Jan Kowalski Usługi " + nip : "Firma " + nip + " sp. z o.o.";
    }

    private static String syntheticKrs(String nip) {
        return "00009" + nip.substring(5);
    }

    private Reply ok(JsonNode body) {
        return new Reply(200, json.writeValueAsString(body));
    }

    private static Reply notFound() {
        return new Reply(404, "{\"message\":\"not found\"}");
    }

    private static void delay(long ms) {
        if (ms <= 0) {
            return;
        }
        try {
            Thread.sleep(Math.min(ms, 600_000));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RegistryUnavailableException("interrupted (timeout)");
        }
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> q = new LinkedHashMap<>();
        if (raw == null || raw.isBlank()) {
            return q;
        }
        for (String part : raw.split("&")) {
            int i = part.indexOf('=');
            String k = java.net.URLDecoder.decode(i < 0 ? part : part.substring(0, i), StandardCharsets.UTF_8);
            String v = i < 0 ? "" : java.net.URLDecoder.decode(part.substring(i + 1), StandardCharsets.UTF_8);
            q.put(k, v);
        }
        return q;
    }
}
