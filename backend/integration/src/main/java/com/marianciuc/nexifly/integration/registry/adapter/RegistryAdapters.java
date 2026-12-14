package com.marianciuc.nexifly.integration.registry.adapter;

import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.marianciuc.nexifly.integration.registry.RegistryName;
import com.marianciuc.nexifly.integration.registry.RegistryPorts;
import com.marianciuc.nexifly.integration.registry.RegistryRecord;
import com.marianciuc.nexifly.integration.registry.RegistryRecord.Address;
import com.marianciuc.nexifly.integration.registry.RegistryRecord.Representative;
import com.marianciuc.nexifly.integration.registry.RegistryUnavailableException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The five registry adapters (note 24 §5.5): each translates its registry's own model into the canonical
 * {@link RegistryRecord} - the anti-corruption part of the ACL. Transport (MOCK stubs or LIVE HTTP) is injected.
 */
public final class RegistryAdapters {

    private static final Pattern NIP = Pattern.compile("\\d{10}");
    private static final Pattern ADDRESS = Pattern.compile("^(.*?),\\s*(\\d{2}-\\d{3})\\s+(.+)$");

    private RegistryAdapters() {
    }

    abstract static class Base {
        final RegistryTransports transports;
        final JsonMapper json;
        final Clock clock;

        Base(RegistryTransports transports, JsonMapper json, Clock clock) {
            this.transports = transports;
            this.json = json;
            this.clock = clock;
        }

        /** @return body of a 2xx reply, empty for 404/204 (not found), else UNAVAILABLE */
        Optional<JsonNode> call(RegistryName registry, String path) {
            RegistryTransport.Reply reply = transports.get(registry, path);
            if (reply.notFound() || reply.status() == 204) {
                return Optional.empty();
            }
            if (!reply.ok()) {
                throw new RegistryUnavailableException(registry + " answered HTTP " + reply.status());
            }
            try {
                return Optional.of(json.readTree(reply.body()));
            } catch (RuntimeException e) {
                throw new RegistryUnavailableException(registry + " answered a malformed body", e);
            }
        }

        static String requireId(String id) {
            if (id == null || !NIP.matcher(id).matches()) {
                throw new IllegalArgumentException("identifier must be 10 digits");
            }
            return id;
        }
    }

    // ------------------------------------------------------------------------------------------ Biała lista VAT

    /** {@code GET /api/search/nip/{nip}?date=} and, for an IBAN not on the list, {@code /api/check/nip/{nip}/bank-account/{nrb}}. */
    public static final class WhiteListAdapter extends Base implements RegistryPorts.VatWhiteListPort {

        public WhiteListAdapter(RegistryTransports t, JsonMapper json, Clock clock) {
            super(t, json, clock);
        }

        @Override
        public Optional<RegistryRecord> check(String nip, String iban) {
            requireId(nip);
            String date = LocalDate.now(clock).toString();
            RegistryTransport.Reply reply = transports.get(RegistryName.VAT_WHITELIST, "/api/search/nip/" + nip + "?date=" + date);
            if (reply.status() == 400 || reply.notFound()) {
                return Optional.empty();                       // WL-1xx: not a VAT taxpayer / unknown NIP
            }
            if (!reply.ok()) {
                throw new RegistryUnavailableException("VAT_WHITELIST answered HTTP " + reply.status());
            }
            JsonNode subject = json.readTree(reply.body()).path("result").path("subject");
            if (subject.isMissingNode() || subject.isNull()) {
                return Optional.empty();
            }
            Set<String> ibans = new LinkedHashSet<>();
            subject.path("accountNumbers").forEach(a -> ibans.add("PL" + a.asString()));
            Boolean assigned = null;
            String nrb = nrb(iban);
            if (nrb != null) {
                assigned = ibans.contains("PL" + nrb);
                if (!assigned) {
                    Optional<JsonNode> check = call(RegistryName.VAT_WHITELIST,
                            "/api/check/nip/" + nip + "/bank-account/" + nrb + "?date=" + date);
                    assigned = check.map(c -> "TAK".equalsIgnoreCase(c.path("result").path("accountAssigned").asString()))
                            .orElse(false);
                    if (assigned) {
                        ibans.add("PL" + nrb);
                    }
                }
            }
            String addr = text(subject, "workingAddress");
            if (addr == null) {
                addr = text(subject, "residenceAddress");
            }
            return Optional.of(RegistryRecord.builder()
                    .legalName(text(subject, "name"))
                    .statusVat(text(subject, "statusVat"))
                    .regon(text(subject, "regon"))
                    .krs(text(subject, "krs"))
                    .address(parseAddress(addr))
                    .startDate(date(text(subject, "registrationLegalDate")))
                    .active(text(subject, "removalDate") == null)
                    .ibans(List.copyOf(ibans))
                    .ibanAssigned(assigned)
                    .build());
        }

        /** 26-digit NRB of a Polish IBAN, else null (foreign / blank IBANs are not checked against the list). */
        static String nrb(String iban) {
            if (iban == null) {
                return null;
            }
            String n = iban.replaceAll("\\s", "").toUpperCase(Locale.ROOT);
            if (n.startsWith("PL")) {
                n = n.substring(2);
            }
            return n.matches("\\d{26}") ? n : null;
        }
    }

    // ------------------------------------------------------------------------------------------ GUS REGON

    /** BIR1 is SOAP + key: the stand serves its report as JSON stubs ({@code /bir/regon/{nip}}); LIVE is planned. */
    public static final class RegonAdapter extends Base implements RegistryPorts.RegonPort {

        public RegonAdapter(RegistryTransports t, JsonMapper json, Clock clock) {
            super(t, json, clock);
        }

        @Override
        public Optional<RegistryRecord> find(String nip) {
            requireId(nip);
            return call(RegistryName.REGON, "/bir/regon/" + nip).map(r -> {
                LocalDate end = date(text(r, "dataZakonczeniaDzialalnosci"));
                return RegistryRecord.builder()
                        .legalName(text(r, "nazwa"))
                        .address(new Address(text(r, "ulica"), text(r, "kodPocztowy"), text(r, "miejscowosc")))
                        .regon(text(r, "regon"))
                        .krs(text(r, "krs"))
                        .pkd(text(r, "pkdPrzewazajace"))
                        .startDate(date(text(r, "dataRozpoczeciaDzialalnosci")))
                        .endDate(end)
                        .active(end == null)
                        .legalForm(text(r, "formaPrawna"))
                        .entityType(text(r, "typ"))
                        .build();
            });
        }
    }

    // ------------------------------------------------------------------------------------------ KRS

    /** {@code GET /api/krs/OdpisAktualny/{krs}?rejestr=P&format=json} (api-krs.ms.gov.pl). */
    public static final class KrsAdapter extends Base implements RegistryPorts.KrsPort {

        public KrsAdapter(RegistryTransports t, JsonMapper json, Clock clock) {
            super(t, json, clock);
        }

        @Override
        public Optional<RegistryRecord> extract(String krs) {
            requireId(krs);
            return call(RegistryName.KRS, "/api/krs/OdpisAktualny/" + krs + "?rejestr=P&format=json").map(root -> {
                JsonNode odpis = root.path("odpis");
                JsonNode dane = odpis.path("dane");
                JsonNode podmiot = dane.path("dzial1").path("danePodmiotu");
                JsonNode adres = dane.path("dzial1").path("siedzibaIAdres").path("adres");
                List<Representative> reps = new ArrayList<>();
                dane.path("dzial2").path("reprezentacja").path("sklad").forEach(p -> reps.add(new Representative(
                        titleCase(p.path("imiona").path("imie").asString("")),
                        titleCase(p.path("nazwisko").path("nazwiskoICzlon").asString("")),
                        text(p, "funkcjaWOrganie"))));
                JsonNode dzial6 = dane.path("dzial6");
                List<String> flags = new ArrayList<>();
                if (present(dzial6, "likwidacja")) {
                    flags.add("LIQUIDATION");
                }
                if (present(dzial6, "postepowanieUpadlosciowe") || present(dzial6, "upadlosc")) {
                    flags.add("BANKRUPTCY");
                }
                if (present(dzial6, "postepowanieRestrukturyzacyjne")) {
                    flags.add("RESTRUCTURING");
                }
                boolean deleted = text(odpis.path("naglowekA"), "dataWykreslenia") != null;
                String street = street(adres);
                return RegistryRecord.builder()
                        .legalName(text(podmiot, "nazwa"))
                        .legalForm(shortForm(text(podmiot, "formaPrawna")))
                        .krs(text(odpis.path("naglowekA"), "numerKRS"))
                        .regon(regon9(text(podmiot.path("identyfikatory"), "regon")))
                        .address(street == null ? null : new Address(street, text(adres, "kodPocztowy"),
                                titleCase(text(adres, "miejscowosc"))))
                        .startDate(date(text(odpis.path("naglowekA"), "dataRejestracjiWKRS")))
                        .active(!deleted)
                        .representatives(reps)
                        .flags(flags)
                        .build();
            });
        }

        /**
         * The live KRS splits the street: {@code ulica "CHEMIKÓW", nrDomu "7", nrLokalu}; a village address has no
         * {@code ulica} (then the locality carries the house number). Upper case → title case, "UL." → "ul.".
         */
        static String street(JsonNode adres) {
            String base = text(adres, "ulica");
            String house = text(adres, "nrDomu");
            if (base == null) {
                base = house == null ? null : text(adres, "miejscowosc");
            }
            if (base == null) {
                return null;
            }
            String flat = text(adres, "nrLokalu");
            String number = house == null ? "" : " " + house + (flat == null ? "" : "/" + flat);
            return titleCaseStreet(base) + number;
        }

        /** KRS reports the 14-digit REGON of the main unit ("61018820100000"); the canonical form is its 9 digits. */
        static String regon9(String regon) {
            return regon != null && regon.matches("\\d{9}00000") ? regon.substring(0, 9) : regon;
        }

        static String shortForm(String krsForm) {
            if (krsForm == null) {
                return null;
            }
            return switch (krsForm.toUpperCase(Locale.ROOT)) {
                case "SPÓŁKA Z OGRANICZONĄ ODPOWIEDZIALNOŚCIĄ" -> "sp. z o.o.";
                case "SPÓŁKA AKCYJNA" -> "S.A.";
                case "PROSTA SPÓŁKA AKCYJNA" -> "P.S.A.";
                case "SPÓŁKA JAWNA" -> "sp. j.";
                case "SPÓŁKA KOMANDYTOWA" -> "sp. k.";
                case "SPÓŁKA KOMANDYTOWO-AKCYJNA" -> "S.K.A.";
                case "SPÓŁKA PARTNERSKA" -> "sp. p.";
                default -> krsForm;
            };
        }

        private static boolean present(JsonNode n, String field) {
            JsonNode v = n.path(field);
            return !v.isMissingNode() && !v.isNull() && !(v.isObject() && v.isEmpty());
        }
    }

    // ------------------------------------------------------------------------------------------ CEIDG

    /**
     * {@code GET /api/ceidg/v3/firmy?nip=} (dane.biznes.gov.pl, bearer token): sole traders. v2 is retired - the live
     * gateway answers 404 "No context-path matches the request URI" (checked 2026-11-28, BL-54).
     */
    public static final class CeidgAdapter extends Base implements RegistryPorts.CeidgPort {

        public CeidgAdapter(RegistryTransports t, JsonMapper json, Clock clock) {
            super(t, json, clock);
        }

        @Override
        public Optional<RegistryRecord> find(String nip) {
            requireId(nip);
            return call(RegistryName.CEIDG, "/api/ceidg/v3/firmy?nip=" + nip)
                    .map(root -> root.path("firmy"))
                    .filter(f -> f.isArray() && !f.isEmpty())
                    .map(f -> {
                        JsonNode firm = f.get(0);
                        String status = firm.path("status").asString("").toUpperCase(Locale.ROOT);
                        boolean active = "AKTYWNY".equals(status);
                        JsonNode owner = firm.path("wlasciciel");
                        JsonNode a = firm.path("adresDzialalnosci");
                        String street = text(a, "ulica");
                        return RegistryRecord.builder()
                                .legalName(text(firm, "nazwa"))
                                .legalForm("JDG")
                                .active(active)
                                .flags(active ? List.of() : List.of("SUSPENDED"))
                                .startDate(date(text(firm, "dataRozpoczecia")))
                                .address(street == null ? null : new Address(
                                        (street + " " + a.path("budynek").asString("")).trim(), text(a, "kod"), text(a, "miasto")))
                                .representatives(List.of(new Representative(text(owner, "imie"), text(owner, "nazwisko"),
                                        "WŁAŚCICIEL")))
                                .build();
                    });
        }
    }

    // ------------------------------------------------------------------------------------------ VIES

    /** {@code GET /taxation_customs/vies/rest-api/ms/PL/vat/{nip}} (EC VIES REST). */
    public static final class ViesAdapter extends Base implements RegistryPorts.ViesPort {

        private static final Set<String> UNAVAILABLE = Set.of("MS_UNAVAILABLE", "MS_MAX_CONCURRENT_REQ", "TIMEOUT",
                "SERVICE_UNAVAILABLE", "GLOBAL_MAX_CONCURRENT_REQ");

        public ViesAdapter(RegistryTransports t, JsonMapper json, Clock clock) {
            super(t, json, clock);
        }

        @Override
        public Optional<RegistryRecord> check(String nip) {
            requireId(nip);
            return call(RegistryName.VIES, "/taxation_customs/vies/rest-api/ms/PL/vat/" + nip).map(r -> {
                String userError = r.path("userError").asString("");
                if (UNAVAILABLE.contains(userError)) {
                    throw new RegistryUnavailableException("VIES: " + userError);
                }
                String name = text(r, "name");
                return RegistryRecord.builder()
                        .vatEuValid(r.path("isValid").asBoolean(false))
                        .legalName("---".equals(name) ? null : name)
                        .build();
            });
        }
    }

    // ------------------------------------------------------------------------------------------ helpers

    static String text(JsonNode n, String field) {
        JsonNode v = n.path(field);
        if (v.isMissingNode() || v.isNull()) {
            return null;
        }
        String s = v.asString();
        return s == null || s.isBlank() ? null : s.trim();
    }

    static LocalDate date(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return LocalDate.parse(raw.length() > 10 ? raw.substring(0, 10) : raw);
        } catch (RuntimeException e) {
            try {
                return LocalDate.parse(raw, DateTimeFormatter.ofPattern("dd.MM.yyyy"));
            } catch (RuntimeException ignored) {
                return null;
            }
        }
    }

    static Address parseAddress(String raw) {
        if (raw == null) {
            return null;
        }
        Matcher m = ADDRESS.matcher(raw.trim());
        if (!m.matches()) {
            return new Address(raw.trim(), null, null);
        }
        return new Address(titleCaseStreet(m.group(1)), m.group(2), titleCase(m.group(3)));
    }

    /** KRS / white list write names in upper case: "ZIELIŃSKA" → "Zielińska", "KOWAL-NOWAK" → "Kowal-Nowak". */
    static String titleCase(String s) {
        if (s == null || s.isBlank()) {
            return s;
        }
        StringBuilder out = new StringBuilder();
        boolean start = true;
        for (char ch : s.trim().toLowerCase(Locale.of("pl")).toCharArray()) {
            out.append(start ? Character.toUpperCase(ch) : ch);
            start = ch == ' ' || ch == '-';
        }
        return out.toString();
    }

    private static String titleCaseStreet(String s) {
        String t = titleCase(s);
        return t.startsWith("Ul. ") ? "ul. " + t.substring(4) : t;
    }
}
