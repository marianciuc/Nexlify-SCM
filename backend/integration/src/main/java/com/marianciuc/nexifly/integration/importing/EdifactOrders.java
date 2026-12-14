package com.marianciuc.nexifly.integration.importing;

import com.marianciuc.nexifly.integration.importing.EdifactParser.Segment;
import com.marianciuc.nexifly.integration.importing.ImportDtos.IssueValue;
import com.marianciuc.nexifly.integration.importing.RowValidator.RowError;
import com.marianciuc.nexifly.integration.importing.RowValidator.ValidatedRow;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.regex.Pattern;
import tools.jackson.databind.json.JsonMapper;

/**
 * EDIFACT ORDERS D96A subset of note 24 §5.4 mapped onto the ORDERS import pipeline: one ORDERS message
 * (UNH…UNT) = one import row = one order draft for buyer review ({@code requiresReview=true}, orders creates a
 * DRAFT with flag REVIEW). Supported: UNB/UNZ, UNH/UNT, BGM, DTM+137/2, NAD+BY/SU/DP, CUX, LIN, PIA, QTY+21,
 * PRI+AAA, UNS, CNT+2. Anything else is ignored with a warning in the row values.
 *
 * <p>Interchange-level problems (no UNB/UNZ, UNZ count or reference mismatch, a message without UNT) reject the
 * file; message-level problems fail only that row. GTIN/GLN are resolved through {@code ExternalRef} of the
 * connection: {@code GTIN → offerId}, {@code LOCATION}/{@code GLN → locationId}, {@code GLN → companyId};
 * a UUID in LIN/PIA/NAD is taken as the Nexlify id itself.
 */
public final class EdifactOrders {

    public static final String FORMAT = "EDIFACT ORDERS D96A";
    /** ExternalRef entities used for EDI resolution (the import kinds OFFERS…LOCATION are entities too). */
    public static final String REF_GTIN = "GTIN";
    public static final String REF_GLN = "GLN";

    private static final Set<String> SUPPORTED = Set.of("UNH", "UNT", "BGM", "DTM", "NAD", "CUX", "LIN", "PIA",
            "QTY", "PRI", "UNS", "CNT");
    /** BGM 1225: cancellation, deletion, change, replace — not a new order. */
    private static final Set<String> REJECTED_FUNCTIONS = Set.of("1", "3", "4", "5");
    private static final Pattern UUID_RE =
            Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
    private static final Pattern NUMBER = Pattern.compile("^\\d{1,12}([.,]\\d{1,6})?$");

    private EdifactOrders() {
    }

    /** One ORDERS message with its 1-based position in the interchange. */
    public record Message(int no, List<Segment> segments) {
    }

    /** Looks up {@code ExternalRef.internalId} by (entity, externalId) for the import's connection. */
    public interface References extends BiFunction<String, String, Optional<String>> {
    }

    /**
     * GTIN → offer id of the given seller (null = any seller, must be unambiguous); throws {@link LookupFailed}
     * when the catalog cannot be asked.
     */
    @FunctionalInterface
    public interface OfferFinder {
        Optional<String> find(String gtin, String sellerId);
    }

    public static class LookupFailed extends RuntimeException {
        public LookupFailed(String message) {
            super(message);
        }
    }

    public static boolean isEdifact(String content) {
        return EdifactParser.looksLikeEdifact(content);
    }

    /** Interchange envelope check; returns the ORDERS messages. Throws {@link ImportParser.FileRejected}. */
    public static List<Message> messages(String content) {
        List<Segment> segments = EdifactParser.parse(content);
        Segment unb = segments.getFirst();
        if (!"UNB".equals(unb.tag())) {
            throw new ImportParser.FileRejected("Wymiana EDIFACT musi zaczynać się segmentem UNB (jest "
                    + unb.tag() + ").");
        }
        Segment unz = segments.getLast();
        if (!"UNZ".equals(unz.tag())) {
            throw new ImportParser.FileRejected("Wymiana EDIFACT musi kończyć się segmentem UNZ (jest "
                    + unz.tag() + ").");
        }
        List<Message> messages = new ArrayList<>();
        List<Segment> current = null;
        for (Segment s : segments.subList(1, segments.size() - 1)) {
            switch (s.tag()) {
                case "UNG", "UNE" -> throw new ImportParser.FileRejected(
                        "Grupy funkcjonalne (UNG/UNE) nie są obsługiwane; wyślij komunikaty bezpośrednio w UNB.");
                case "UNB", "UNZ" -> throw new ImportParser.FileRejected(
                        "Plik zawiera więcej niż jedną wymianę (segment " + s.tag() + " nr " + s.index() + ").");
                case "UNH" -> {
                    if (current != null) {
                        throw new ImportParser.FileRejected("Komunikat " + (messages.size() + 1)
                                + " nie jest zamknięty segmentem UNT przed kolejnym UNH.");
                    }
                    current = new ArrayList<>();
                    current.add(s);
                }
                case "UNT" -> {
                    if (current == null) {
                        throw new ImportParser.FileRejected("Segment UNT nr " + s.index() + " bez UNH.");
                    }
                    current.add(s);
                    messages.add(new Message(messages.size() + 1, List.copyOf(current)));
                    current = null;
                }
                default -> {
                    if (current == null) {
                        throw new ImportParser.FileRejected("Segment " + s.tag() + " nr " + s.index()
                                + " leży poza komunikatem (UNH…UNT).");
                    }
                    current.add(s);
                }
            }
        }
        if (current != null) {
            throw new ImportParser.FileRejected("Komunikat " + (messages.size() + 1) + " nie ma segmentu UNT.");
        }
        if (messages.isEmpty()) {
            throw new ImportParser.FileRejected("Wymiana EDIFACT nie zawiera komunikatów.");
        }
        String count = unz.value(0);
        if (!count.equals(String.valueOf(messages.size()))) {
            throw new ImportParser.FileRejected("UNZ deklaruje " + count + " komunikatów, a plik zawiera "
                    + messages.size() + ".");
        }
        if (!unz.value(1).equals(unb.value(4))) {
            throw new ImportParser.FileRejected("Numer kontrolny UNZ „" + unz.value(1)
                    + "” nie zgadza się z UNB „" + unb.value(4) + "”.");
        }
        return messages;
    }

    /** Validates and normalizes every message into a row of the ORDERS pipeline. */
    public static List<ValidatedRow> validate(List<Message> messages, References refs, JsonMapper json) {
        return validate(messages, refs, (gtin, seller) -> refs.apply(REF_GTIN, gtin), json);
    }

    public static List<ValidatedRow> validate(List<Message> messages, References refs, OfferFinder offers,
                                              JsonMapper json) {
        Map<String, Integer> firstMessage = new HashMap<>();
        List<ValidatedRow> rows = new ArrayList<>(messages.size());
        for (Message m : messages) {
            rows.add(new MessageMapper(m, refs, offers, json, firstMessage).map());
        }
        return rows;
    }

    /** Maps one message; the first error wins (as for CSV rows). */
    private static final class MessageMapper {

        private final Message message;
        private final References refs;
        private final OfferFinder offers;
        private final JsonMapper json;
        private final Map<String, Integer> firstMessage;
        private final List<IssueValue> values = new ArrayList<>();
        private final Set<String> ignored = new LinkedHashSet<>();
        private final List<String> notes = new ArrayList<>();
        private final Map<String, String> n = new LinkedHashMap<>();
        private final List<Map<String, String>> lines = new ArrayList<>();
        private String number = "";
        private RowError error;

        MessageMapper(Message message, References refs, OfferFinder offers, JsonMapper json,
                      Map<String, Integer> firstMessage) {
            this.message = message;
            this.refs = refs;
            this.offers = offers;
            this.json = json;
            this.firstMessage = firstMessage;
        }

        ValidatedRow map() {
            List<Segment> segs = message.segments();
            Segment unh = segs.getFirst();
            Segment unt = segs.getLast();
            values.add(new IssueValue("UNH", unh.raw()));
            String type = unh.value(1, 0) + ":" + unh.value(1, 1) + ":" + unh.value(1, 2);
            if (!"ORDERS".equals(unh.value(1, 0)) || !"D".equals(unh.value(1, 1)) || !"96A".equals(unh.value(1, 2))) {
                fail(IssueCatalog.EDI_MESSAGE_UNSUPPORTED, "UNH", type, null);
            }
            String declared = unt.value(0);
            if (error == null && !declared.equals(String.valueOf(segs.size()))) {
                fail(IssueCatalog.EDI_CONTROL_COUNT, "UNT", "UNT", "UNT=" + declared + ", segmentów " + segs.size());
            }
            if (error == null && !unt.value(1).equals(unh.value(0))) {
                fail(IssueCatalog.EDI_CONTROL_COUNT, "UNT", "UNT", "referencja UNT " + unt.value(1)
                        + " ≠ UNH " + unh.value(0));
            }
            boolean summary = false;
            Map<String, String> line = null;
            String lineLabel = null;
            for (Segment s : segs.subList(1, segs.size() - 1)) {
                String label = label(s, lineLabel, summary);
                values.add(new IssueValue(label, s.raw()));
                if (!SUPPORTED.contains(s.tag())) {
                    ignored.add(s.tag());
                    continue;
                }
                switch (s.tag()) {
                    case "BGM" -> bgm(s, label);
                    case "DTM" -> {
                        if (line == null && !summary) {
                            dtm(s, label);
                        } else {
                            ignored.add("DTM+" + s.value(0, 0) + " (pozycja)");
                        }
                    }
                    case "NAD" -> nad(s);
                    case "CUX" -> putIfPresent("currency", s.value(0, 1));
                    case "LIN" -> {
                        line = new LinkedHashMap<>();
                        lines.add(line);
                        String no = s.value(0).isEmpty() ? String.valueOf(lines.size()) : s.value(0);
                        lineLabel = "LIN " + no;
                        values.set(values.size() - 1, new IssueValue(lineLabel, s.raw()));
                        line.put("lineNo", no);
                        line.put("@label", lineLabel);
                        String id = s.value(2, 0);
                        if (!id.isEmpty()) {
                            line.put("itemId", id);
                            line.put("itemType", s.value(2, 1));
                        }
                    }
                    case "PIA" -> {
                        if (line != null) {
                            for (int e = 1; e < s.elements().size(); e++) {
                                String id = s.value(e, 0);
                                if (!id.isEmpty()) {
                                    line.putIfAbsent("pia:" + s.value(e, 1), id);
                                }
                            }
                        } else {
                            ignored.add("PIA (nagłówek)");
                        }
                    }
                    case "QTY" -> {
                        if (line != null && "21".equals(s.value(0, 0))) {
                            line.put("qtyRaw", s.value(0, 1));
                            line.put("@qtyLabel", label);
                        } else {
                            ignored.add("QTY+" + s.value(0, 0));
                        }
                    }
                    case "PRI" -> {
                        if (line != null && "AAA".equals(s.value(0, 0))) {
                            line.put("priceRaw", s.value(0, 1));
                            line.put("@priceLabel", label);
                        } else {
                            ignored.add("PRI+" + s.value(0, 0));
                        }
                    }
                    case "UNS" -> {
                        summary = true;
                        line = null;
                        lineLabel = null;
                    }
                    case "CNT" -> cnt(s, label);
                    default -> { }
                }
            }
            if (error == null && number.isEmpty()) {
                fail(IssueCatalog.EDI_DOCUMENT_NUMBER_MISSING, "BGM", "", null);
            }
            if (error == null && lines.isEmpty()) {
                fail(IssueCatalog.EDI_NO_LINES, "LIN", "", null);
            }
            List<Map<String, String>> out = new ArrayList<>();
            for (Map<String, String> l : lines) {
                if (error != null) {
                    break;
                }
                Map<String, String> mapped = line(l);
                if (mapped != null) {
                    out.add(mapped);
                }
            }
            if (!ignored.isEmpty()) {
                values.add(new IssueValue("ostrzeżenie", "Pominięto nieobsługiwane segmenty: "
                        + String.join(", ", ignored)));
            }
            notes.forEach(note -> values.add(new IssueValue("ostrzeżenie", note)));
            if (error != null) {
                return new ValidatedRow(message.no(), number, List.copyOf(values), null, error);
            }
            Map<String, String> normalized = new LinkedHashMap<>();
            normalized.put("externalId", number);
            normalized.put("nr", number);
            normalized.put("format", FORMAT);
            normalized.put("requiresReview", "true");
            normalized.putAll(n);
            normalized.put("lines", json.writeValueAsString(out));
            return new ValidatedRow(message.no(), number, List.copyOf(values), normalized, null);
        }

        private void bgm(Segment s, String label) {
            number = s.value(1, 0).trim();
            String function = s.value(2, 0);
            if (error != null) {
                return;
            }
            if (number.isEmpty()) {
                fail(IssueCatalog.EDI_DOCUMENT_NUMBER_MISSING, label, "", null);
            } else if (firstMessage.containsKey(number)) {
                fail(IssueCatalog.EDI_DUPLICATE_ORDER, label, number, String.valueOf(firstMessage.get(number)));
            } else if (REJECTED_FUNCTIONS.contains(function)) {
                firstMessage.put(number, message.no());
                fail(IssueCatalog.EDI_FUNCTION_UNSUPPORTED, label, function, null);
            } else {
                firstMessage.put(number, message.no());
                if (!s.value(0, 0).isEmpty() && !"220".equals(s.value(0, 0))) {
                    notes.add("BGM: typ dokumentu " + s.value(0, 0) + " potraktowano jak zamówienie (220).");
                }
            }
        }

        private void dtm(Segment s, String label) {
            String qualifier = s.value(0, 0);
            String key = switch (qualifier) {
                case "2" -> "requestedDeliveryDate";
                case "137" -> "documentDate";
                default -> null;
            };
            if (key == null) {
                ignored.add("DTM+" + qualifier);
                return;
            }
            LocalDate date = date(s.value(0, 1), s.value(0, 2));
            if (date == null) {
                fail(IssueCatalog.EDI_DATE_INVALID, label, s.value(0, 1), null);
            } else {
                n.put(key, date.toString());
            }
        }

        private void nad(Segment s) {
            String qualifier = s.value(0, 0);
            String party = s.value(1, 0).trim();
            if (party.isEmpty()) {
                return;
            }
            switch (qualifier) {
                case "BY" -> n.put("buyerGln", party);
                case "SU" -> {
                    n.put("sellerGln", party);
                    Optional<String> company = isUuid(party) ? Optional.of(party) : refs.apply(REF_GLN, party);
                    company.ifPresent(id -> n.put("sellerCompanyId", id));
                }
                case "DP" -> {
                    n.put("deliveryGln", party);
                    Optional<String> location = isUuid(party) ? Optional.of(party)
                            : refs.apply(ReferenceDataValidator.LOCATION, party).or(() -> refs.apply(REF_GLN, party));
                    location.ifPresentOrElse(id -> n.put("deliveryLocationId", id),
                            () -> notes.add("Miejsce dostawy GLN " + party + " nie jest zmapowane na lokalizację — "
                                    + "zamówienie dostanie domyślny adres dostawy kupującego."));
                }
                default -> ignored.add("NAD+" + qualifier);
            }
        }

        private void cnt(Segment s, String label) {
            if (!"2".equals(s.value(0, 0))) {
                ignored.add("CNT+" + s.value(0, 0));
                return;
            }
            String declared = s.value(0, 1);
            if (error == null && !declared.equals(String.valueOf(lines.size()))) {
                fail(IssueCatalog.EDI_CONTROL_COUNT, label, "CNT+2", "CNT=" + declared + ", pozycji LIN "
                        + lines.size());
            }
        }

        /** Line → {lineNo, offerId, gtin?, quantity, expectedUnitNet?}; null after recording an error. */
        private Map<String, String> line(Map<String, String> l) {
            String label = l.get("@label");
            String no = l.get("lineNo");
            String qtyRaw = l.getOrDefault("qtyRaw", "");
            BigDecimal qty = number(qtyRaw);
            Integer quantity = null;
            if (qty != null && qty.signum() > 0) {
                try {
                    quantity = qty.stripTrailingZeros().intValueExact();
                } catch (ArithmeticException notInteger) {
                    quantity = null;
                }
            }
            if (quantity == null) {
                fail(IssueCatalog.EDI_QTY_INVALID, l.getOrDefault("@qtyLabel", label), qtyRaw, no);
                return null;
            }
            String price = null;
            if (l.containsKey("priceRaw")) {
                BigDecimal p = number(l.get("priceRaw"));
                if (p == null || p.signum() <= 0) {
                    fail(IssueCatalog.EDI_PRICE_INVALID, l.get("@priceLabel"), l.get("priceRaw"), no);
                    return null;
                }
                price = p.toPlainString();
            }
            String gtin = null;
            String offerId = null;
            String itemId = l.get("itemId");
            String itemType = l.getOrDefault("itemType", "");
            if (itemId != null) {
                if (isUuid(itemId)) {
                    offerId = itemId;
                } else if (itemType.isEmpty() || "EN".equals(itemType) || "SRV".equals(itemType)
                        || "UP".equals(itemType)) {
                    if (!RowValidator.isValidGtin(itemId)) {
                        RowError e = RowValidator.err(IssueCatalog.GTIN_INVALID, label, number, itemId, null);
                        error = e;
                        return null;
                    }
                    gtin = itemId;
                }
            }
            for (Map.Entry<String, String> e : l.entrySet()) {
                if (offerId == null && e.getKey().startsWith("pia:") && isUuid(e.getValue())) {
                    offerId = e.getValue();
                }
            }
            if (offerId == null && gtin != null) {
                try {
                    offerId = offers.find(gtin, n.get("sellerCompanyId")).orElse(null);
                } catch (LookupFailed e) {
                    fail(IssueCatalog.DOMAIN_UNAVAILABLE, label, gtin, e.getMessage());
                    return null;
                }
            }
            if (offerId == null) {
                String shown = gtin != null ? gtin : itemId != null ? itemId : "—";
                fail(IssueCatalog.EDI_PRODUCT_UNMAPPED, label, shown, no);
                return null;
            }
            Map<String, String> out = new LinkedHashMap<>();
            out.put("lineNo", no);
            out.put("offerId", offerId);
            if (gtin != null) {
                out.put("gtin", gtin);
            }
            out.put("quantity", String.valueOf(quantity));
            if (price != null) {
                out.put("expectedUnitNet", price);
            }
            return out;
        }

        private void putIfPresent(String key, String value) {
            if (value != null && !value.isBlank()) {
                n.put(key, value.trim());
            }
        }

        private void fail(String code, String column, String value, String arg) {
            if (error == null) {
                error = RowValidator.err(code, column, number, value, arg);
            }
        }
    }

    /**
     * Offer for an EDIFACT line from the inventory GTIN lookup: ACTIVE offers only (orders prices only those), of
     * {@code sellerId} when known; without a seller the match must belong to exactly one seller.
     */
    static Optional<String> pickOffer(List<Map<String, Object>> found, String sellerId) {
        List<Map<String, Object>> active = found == null ? List.of() : found.stream()
                .filter(o -> "ACTIVE".equals(String.valueOf(o.get("status"))))
                .filter(o -> sellerId == null || sellerId.equalsIgnoreCase(String.valueOf(o.get("sellerId"))))
                .toList();
        long sellers = active.stream().map(o -> String.valueOf(o.get("sellerId"))).distinct().count();
        if (active.isEmpty() || sellers > 1) {
            return Optional.empty();
        }
        Object id = active.getFirst().get("id");
        return id == null || String.valueOf(id).isBlank() ? Optional.empty() : Optional.of(String.valueOf(id));
    }

    /** Report column of a segment: {@code DTM+2}, {@code NAD+DP}, {@code QTY+21 (LIN 1)}… */
    static String label(Segment s, String lineLabel, boolean summary) {
        String q = s.value(0, 0);
        String base = switch (s.tag()) {
            case "DTM", "NAD", "QTY", "PRI", "CNT", "PIA" -> q.isEmpty() ? s.tag() : s.tag() + "+" + q;
            default -> s.tag();
        };
        return lineLabel != null && !summary && !"LIN".equals(s.tag()) ? base + " (" + lineLabel + ")" : base;
    }

    /** DTM 2380 in format 2379 = 102 (CCYYMMDD, default), 203 (CCYYMMDDHHMM) or 101 (YYMMDD); null if invalid. */
    static LocalDate date(String value, String format) {
        String f = format == null || format.isEmpty() ? "102" : format;
        try {
            return switch (f) {
                case "102" -> value.length() == 8 ? LocalDate.parse(value, DateTimeFormatter.BASIC_ISO_DATE) : null;
                case "203" -> value.length() == 12
                        ? LocalDate.parse(value.substring(0, 8), DateTimeFormatter.BASIC_ISO_DATE) : null;
                case "101" -> value.length() == 6 ? LocalDate.parse("20" + value, DateTimeFormatter.BASIC_ISO_DATE)
                        : null;
                default -> null;
            };
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** EDIFACT numeric: '.' or ',' as decimal mark (ISO 9735 accepts both). */
    static BigDecimal number(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        if (!NUMBER.matcher(s).matches()) {
            return null;
        }
        return new BigDecimal(s.replace(',', '.'));
    }

    static boolean isUuid(String s) {
        return s != null && UUID_RE.matcher(s.trim()).matches();
    }
}
