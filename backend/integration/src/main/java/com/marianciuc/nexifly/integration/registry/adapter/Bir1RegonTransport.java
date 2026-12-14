package com.marianciuc.nexifly.integration.registry.adapter;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import com.marianciuc.nexifly.integration.registry.RegistryName;
import com.marianciuc.nexifly.integration.registry.RegistryUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * LIVE REGON: GUS BIR1.1 SOAP 1.2 ({@code UslugaBIRzewnPubl.svc}) behind the adapter's {@code /bir/regon/{nip}}
 * contract. Flow: {@code Zaloguj(key)} → sid (HTTP header {@code sid}, reused until {@code sessionTtl}; GUS drops it
 * after 60 min idle) → {@code DaneSzukajPodmioty(Nip)} → {@code DanePobierzPelnyRaport} (BIR11OsPrawna + Pkd for
 * Typ P, BIR11OsFizyczna… + Pkd for Typ F) → the JSON report the MOCK stubs serve, so {@code RegonAdapter} maps both
 * the same way. {@code Wyloguj} on session replacement and on shutdown.
 * <p>
 * Not found = {@code ErrorCode 4} inside the search result → 404. An empty result means the sid is no longer valid →
 * one re-login + retry, then UNAVAILABLE. The URL comes only from configuration (A10); the key only from env/profile.
 */
public class Bir1RegonTransport implements RegistryTransport, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(Bir1RegonTransport.class);
    private static final Pattern PATH = Pattern.compile("^/bir/regon/(\\d{10})$");
    private static final Pattern ENVELOPE = Pattern.compile("<(\\w+:)?Envelope[\\s>].*</(\\w+:)?Envelope>", Pattern.DOTALL);
    private static final String NS = "http://CIS/BIR/PUBL/2014/07";
    private static final String DATA_NS = "http://CIS/BIR/PUBL/2014/07/DataContract";
    private static final Map<String, String> FIZ_ACTIVITY_REPORT = Map.of(
            "1", "BIR11OsFizycznaDzialalnoscCeidg",
            "2", "BIR11OsFizycznaDzialalnoscRolnicza",
            "3", "BIR11OsFizycznaDzialalnoscPozostala",
            "4", "BIR11OsFizycznaDzialalnoscSkreslonaDo20141108");
    private static final Map<String, String> FORMS = Map.of(
            "SPÓŁKI Z OGRANICZONĄ ODPOWIEDZIALNOŚCIĄ", "sp. z o.o.",
            "SPÓŁKI AKCYJNE", "S.A.",
            "PROSTE SPÓŁKI AKCYJNE", "P.S.A.",
            "SPÓŁKI JAWNE", "sp. j.",
            "SPÓŁKI KOMANDYTOWE", "sp. k.",
            "SPÓŁKI KOMANDYTOWO-AKCYJNE", "S.K.A.",
            "SPÓŁKI PARTNERSKIE", "sp. p.");

    /**
     * GUS serves *.stat.gov.pl under "Certum Trusted Root CA" (Asseco, 2018), which the JDK's cacerts does not carry
     * (only the older Certum CA / Trusted Network CA): stock JDK 25/26 fails with PKIX. Trust = JDK defaults + that
     * root (classpath tls/certum-trusted-root-ca.pem, SHA-256 FE:76:96:57:…:E1:AE:78:FD, same as the OS root stores).
     */
    private static final SSLContext TRUST = trustWithCertumRoot();

    private final URI url;
    private final String key;
    private final Duration timeout;
    private final Duration sessionTtl;
    private final Clock clock;
    private final JsonMapper json;
    private final HttpClient http;

    private String sid;
    private Instant sidAt;

    public Bir1RegonTransport(String url, String key, Duration timeout, Duration sessionTtl, Clock clock, JsonMapper json) {
        if (url == null || url.isBlank() || key == null || key.isBlank()) {
            throw new IllegalArgumentException("BIR1 needs a URL and a user key");
        }
        this.url = URI.create(url.trim());
        this.key = key.trim();
        this.timeout = timeout;
        this.sessionTtl = sessionTtl;
        this.clock = clock;
        this.json = json;
        this.http = HttpClient.newBuilder().connectTimeout(timeout).followRedirects(HttpClient.Redirect.NEVER)
                .sslContext(TRUST).build();
    }

    @Override
    public Reply get(RegistryName registry, String pathAndQuery) {
        Matcher m = PATH.matcher(pathAndQuery);
        if (registry != RegistryName.REGON || !m.matches()) {
            throw new IllegalArgumentException("BIR1 serves only /bir/regon/{nip}: " + pathAndQuery);
        }
        String nip = m.group(1);
        String session = session(false);
        Element hit;
        try {
            hit = search(session, nip);
        } catch (SessionExpired e) {
            session = session(true);
            try {
                hit = search(session, nip);
            } catch (SessionExpired again) {
                throw new RegistryUnavailableException("REGON BIR1: session refused after re-login");
            }
        }
        if (hit == null) {
            return new Reply(404, "");
        }
        return new Reply(200, json.writeValueAsString(report(session, hit)));
    }

    // ------------------------------------------------------------------------------------------ BIR1 calls

    /** @return the first entity of the search, null when GUS says "not found" (ErrorCode 4) */
    private Element search(String session, String nip) throws SessionExpired {
        String result = call("DaneSzukajPodmioty", session, "<ns:DaneSzukajPodmioty><ns:pParametryWyszukiwania>"
                + "<dat:Nip>" + nip + "</dat:Nip></ns:pParametryWyszukiwania></ns:DaneSzukajPodmioty>");
        if (result.isBlank()) {
            throw new SessionExpired();
        }
        List<Element> rows = rows(result);
        if (rows.isEmpty()) {
            throw new RegistryUnavailableException("REGON BIR1 answered an empty search result");
        }
        Element first = rows.getFirst();
        String error = child(first, "ErrorCode");
        if ("4".equals(error)) {
            return null;
        }
        if (error != null) {
            throw new RegistryUnavailableException("REGON BIR1 ErrorCode " + error + ": " + child(first, "ErrorMessageEn"));
        }
        return rows.stream().filter(r -> "P".equals(child(r, "Typ")) || "F".equals(child(r, "Typ")))
                .findFirst().orElse(first);
    }

    private ObjectNode report(String session, Element hit) {
        String regon = child(hit, "Regon");
        String typ = child(hit, "Typ");
        boolean person = typ != null && typ.toUpperCase(Locale.ROOT).endsWith("F");
        ObjectNode out = json.createObjectNode();
        out.put("regon", regon);
        out.put("nip", child(hit, "Nip"));
        out.put("nazwa", child(hit, "Nazwa"));
        out.put("ulica", street(child(hit, "Ulica"), child(hit, "Miejscowosc"), child(hit, "NrNieruchomosci"),
                child(hit, "NrLokalu")));
        out.put("kodPocztowy", child(hit, "KodPocztowy"));
        out.put("miejscowosc", child(hit, "Miejscowosc"));
        out.put("typ", person ? "F" : "P");
        out.put("dataZakonczeniaDzialalnosci", child(hit, "DataZakonczeniaDzialalnosci"));

        Element main = person
                ? firstRow(fullReport(session, regon, FIZ_ACTIVITY_REPORT.getOrDefault(child(hit, "SilosID"),
                        "BIR11OsFizycznaDzialalnoscCeidg")))
                : firstRow(fullReport(session, regon, "BIR11OsPrawna"));
        if (main != null) {
            out.put("dataRozpoczeciaDzialalnosci", bySuffix(main, "dataRozpoczeciaDzialalnosci"));
            String end = bySuffix(main, "dataZakonczeniaDzialalnosci");
            if (end != null) {
                out.put("dataZakonczeniaDzialalnosci", end);
            }
            if (!person) {
                String name = bySuffix(main, "_nazwa");
                if (name != null) {
                    out.put("nazwa", name);
                }
                String register = bySuffix(main, "numerWRejestrzeEwidencji");
                if (register != null && register.matches("\\d{10}")) {
                    out.put("krs", register);
                }
                String form = bySuffix(main, "szczegolnaFormaPrawna_Nazwa");
                out.put("formaPrawna", form == null ? null : FORMS.getOrDefault(form.toUpperCase(Locale.ROOT), form));
            }
        }
        if (person) {
            out.put("formaPrawna", "JDG");
        }
        out.put("pkdPrzewazajace", mainPkd(fullReport(session, regon, person ? "BIR11OsFizycznaPkd" : "BIR11OsPrawnaPkd")));
        return out;
    }

    /** A report call; its failure leaves the fields empty instead of failing the whole lookup. */
    private List<Element> fullReport(String session, String regon, String name) {
        try {
            String result = call("DanePobierzPelnyRaport", session, "<ns:DanePobierzPelnyRaport><ns:pRegon>" + regon
                    + "</ns:pRegon><ns:pNazwaRaportu>" + name + "</ns:pNazwaRaportu></ns:DanePobierzPelnyRaport>");
            List<Element> rows = rows(result);
            return rows.stream().filter(r -> child(r, "ErrorCode") == null).toList();
        } catch (RegistryUnavailableException e) {
            log.warn("REGON BIR1 report {} for {} failed: {}", name, regon, e.getMessage());
            return List.of();
        }
    }

    private synchronized String session(boolean renew) {
        Instant now = clock.instant();
        if (!renew && sid != null && sidAt.plus(sessionTtl).isAfter(now)) {
            return sid;
        }
        String old = sid;
        String fresh = call("Zaloguj", null,
                "<ns:Zaloguj><ns:pKluczUzytkownika>" + key + "</ns:pKluczUzytkownika></ns:Zaloguj>").trim();
        if (fresh.isEmpty()) {
            throw new RegistryUnavailableException("REGON BIR1 login refused (user key)");
        }
        sid = fresh;
        sidAt = now;
        if (old != null && !old.equals(fresh)) {
            logout(old);
        }
        return fresh;
    }

    private void logout(String session) {
        try {
            call("Wyloguj", session, "<ns:Wyloguj><ns:pIdentyfikatorSesji>" + session
                    + "</ns:pIdentyfikatorSesji></ns:Wyloguj>");
        } catch (RuntimeException e) {
            log.debug("REGON BIR1 logout failed: {}", e.getMessage());
        }
    }

    @Override
    public synchronized void close() {
        if (sid != null) {
            logout(sid);
            sid = null;
        }
    }

    /** One SOAP 1.2 call; @return the text of {@code <ActionResult>} (BIR1 returns its data as escaped XML). */
    private String call(String action, String session, String body) {
        String envelope = "<soap:Envelope xmlns:soap=\"http://www.w3.org/2003/05/soap-envelope\" xmlns:ns=\"" + NS
                + "\" xmlns:dat=\"" + DATA_NS + "\"><soap:Header xmlns:wsa=\"http://www.w3.org/2005/08/addressing\">"
                + "<wsa:To>" + url + "</wsa:To><wsa:Action>" + NS + "/IUslugaBIRzewnPubl/" + action + "</wsa:Action>"
                + "</soap:Header><soap:Body>" + body + "</soap:Body></soap:Envelope>";
        HttpRequest.Builder req = HttpRequest.newBuilder(url).timeout(timeout)
                .header("Content-Type", "application/soap+xml; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(envelope, StandardCharsets.UTF_8));
        if (session != null) {
            req.header("sid", session);
        }
        HttpResponse<String> res;
        try {
            res = http.send(req.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new RegistryUnavailableException("REGON BIR1 " + action + " failed: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RegistryUnavailableException("REGON BIR1 " + action + " interrupted", e);
        }
        if (res.statusCode() != 200) {
            throw new RegistryUnavailableException("REGON BIR1 " + action + " answered HTTP " + res.statusCode());
        }
        return resultText(res.body(), action);
    }

    /** The response may be MTOM multipart: take the SOAP envelope out of it and read {@code <ActionResult>}. */
    static String resultText(String body, String action) {
        Matcher m = ENVELOPE.matcher(body);
        if (!m.find()) {
            throw new RegistryUnavailableException("REGON BIR1 " + action + ": no SOAP envelope in the answer");
        }
        Document doc = parse(m.group());
        NodeList results = doc.getElementsByTagNameNS("*", action + "Result");
        return results.getLength() == 0 ? "" : results.item(0).getTextContent();
    }

    // ------------------------------------------------------------------------------------------ XML helpers

    static List<Element> rows(String xml) {
        if (xml == null || xml.isBlank()) {
            return List.of();
        }
        NodeList dane = parse(xml).getElementsByTagName("dane");
        List<Element> out = new ArrayList<>();
        for (int i = 0; i < dane.getLength(); i++) {
            out.add((Element) dane.item(i));
        }
        return out;
    }

    private static Element firstRow(List<Element> rows) {
        return rows.isEmpty() ? null : rows.getFirst();
    }

    static String child(Element row, String name) {
        for (Node n = row.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && name.equals(e.getLocalName() == null ? e.getTagName() : e.getLocalName())) {
                String v = e.getTextContent().trim();
                return v.isEmpty() ? null : v;
            }
        }
        return null;
    }

    /** Report fields carry a prefix ({@code praw_}, {@code fiz_}, {@code fizC_}…): match by suffix. */
    static String bySuffix(Element row, String suffix) {
        Map<String, String> fields = new LinkedHashMap<>();
        for (Node n = row.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e) {
                fields.put(e.getTagName(), e.getTextContent().trim());
            }
        }
        return fields.entrySet().stream()
                .filter(e -> e.getKey().endsWith(suffix) && !e.getValue().isEmpty())
                .map(Map.Entry::getValue).findFirst().orElse(null);
    }

    /** The main PKD ({@code …Przewazajace = 1}), "1920Z" → "19.20.Z". */
    static String mainPkd(List<Element> rows) {
        return rows.stream().filter(r -> "1".equals(bySuffix(r, "Przewazajace")))
                .map(r -> bySuffix(r, "Kod")).filter(k -> k != null).findFirst()
                .map(Bir1RegonTransport::dottedPkd).orElse(null);
    }

    static String dottedPkd(String code) {
        String c = code.replace(".", "").trim().toUpperCase(Locale.ROOT);
        return c.matches("\\d{4}[A-Z]") ? c.substring(0, 2) + "." + c.substring(2, 4) + "." + c.substring(4) : code;
    }

    /** "ul. Test-Wilcza" + 7 + 3 → "ul. Test-Wilcza 7/3"; a village address without a street uses the locality. */
    static String street(String ulica, String locality, String house, String flat) {
        String base = ulica != null ? ulica : house == null ? null : locality;
        if (base == null) {
            return null;
        }
        return base + (house == null ? "" : " " + house + (flat == null ? "" : "/" + flat));
    }

    private static Document parse(String xml) {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(true);
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            f.setXIncludeAware(false);
            f.setExpandEntityReferences(false);
            DocumentBuilder b = f.newDocumentBuilder();
            return b.parse(new InputSource(new StringReader(xml)));
        } catch (Exception e) {
            throw new RegistryUnavailableException("REGON BIR1 answered malformed XML", e);
        }
    }

    static SSLContext trustWithCertumRoot() {
        try (InputStream pem = Bir1RegonTransport.class.getResourceAsStream("/tls/certum-trusted-root-ca.pem")) {
            TrustManagerFactory defaults = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            defaults.init((KeyStore) null);
            KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
            store.load(null, null);
            int i = 0;
            for (TrustManager tm : defaults.getTrustManagers()) {
                if (tm instanceof X509TrustManager x) {
                    for (X509Certificate c : x.getAcceptedIssuers()) {
                        store.setCertificateEntry("jdk-" + i++, c);
                    }
                }
            }
            store.setCertificateEntry("certum-trusted-root-ca",
                    CertificateFactory.getInstance("X.509").generateCertificate(pem));
            TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tmf.init(store);
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, tmf.getTrustManagers(), null);
            return ctx;
        } catch (Exception e) {
            throw new IllegalStateException("cannot build the BIR1 trust store", e);
        }
    }

    private static final class SessionExpired extends Exception {
        SessionExpired() {
            super(null, null, false, false);
        }
    }
}
