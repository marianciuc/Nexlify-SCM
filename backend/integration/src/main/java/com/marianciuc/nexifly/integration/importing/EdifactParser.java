package com.marianciuc.nexifly.integration.importing;

import java.util.ArrayList;
import java.util.List;

/**
 * UN/EDIFACT syntax level (ISO 9735, syntax versions 3/4): optional {@code UNA} service string advice, segment
 * terminator, data-element and component separators and the release character. Produces segments with their
 * elements split into components; no message semantics (see {@link EdifactOrders}). Stdlib only.
 */
public final class EdifactParser {

    /** Separators of one interchange; ISO 9735 defaults unless the interchange starts with UNA. */
    public record Delimiters(char component, char element, char decimal, char release, char segment) {
        public static final Delimiters DEFAULT = new Delimiters(':', '+', '.', '?', '\'');
    }

    /**
     * One segment: {@code elements.get(0)} is the first data element after the tag; every element is a list of
     * components (a simple element has one). {@code index} is the 1-based position in the interchange (UNA excluded).
     */
    public record Segment(String tag, List<List<String>> elements, int index, String raw) {

        /** Component {@code c} of element {@code e} (both 0-based); "" when absent. */
        public String value(int e, int c) {
            if (e >= elements.size()) {
                return "";
            }
            List<String> comps = elements.get(e);
            return c < comps.size() ? comps.get(c) : "";
        }

        public String value(int e) {
            return value(e, 0);
        }
    }

    private EdifactParser() {
    }

    /** True when the text looks like an EDIFACT interchange (UNA or UNB first, after BOM / whitespace). */
    public static boolean looksLikeEdifact(String content) {
        if (content == null) {
            return false;
        }
        String t = content.startsWith("\uFEFF") ? content.substring(1) : content;
        t = t.stripLeading();
        return t.startsWith("UNA") && t.length() >= 9
                || t.length() > 4 && t.startsWith("UNB") && !Character.isLetterOrDigit(t.charAt(3));
    }

    public static List<Segment> parse(String content) {
        if (content == null || content.isBlank()) {
            throw new ImportParser.FileRejected("Plik EDIFACT jest pusty.");
        }
        String text = content.startsWith("\uFEFF") ? content.substring(1) : content;
        text = text.stripLeading();
        Delimiters d = Delimiters.DEFAULT;
        int pos = 0;
        if (text.startsWith("UNA")) {
            if (text.length() < 9) {
                throw new ImportParser.FileRejected("Segment UNA jest niepełny (wymagane 6 znaków usługowych).");
            }
            d = new Delimiters(text.charAt(3), text.charAt(4), text.charAt(5), text.charAt(6), text.charAt(8));
            if (d.component() == d.element() || d.element() == d.segment() || d.component() == d.segment()
                    || d.release() == d.segment() || d.release() == d.element() || d.release() == d.component()) {
                throw new ImportParser.FileRejected("Segment UNA definiuje niejednoznaczne separatory.");
            }
            pos = 9;
        }
        return split(text, pos, d);
    }

    static List<Segment> split(String text, int start, Delimiters d) {
        List<Segment> segments = new ArrayList<>();
        List<List<String>> elements = new ArrayList<>();
        List<String> components = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        StringBuilder raw = new StringBuilder();
        boolean any = false;
        int i = start;
        int n = text.length();
        while (i < n) {
            char c = text.charAt(i);
            if (c == d.release() && d.release() != ' ') {
                if (i + 1 >= n) {
                    throw new ImportParser.FileRejected("Znak zwolnienia „" + d.release()
                            + "” na końcu pliku nie poprzedza żadnego znaku.");
                }
                char next = text.charAt(i + 1);
                current.append(next);
                raw.append(c).append(next);
                any = true;
                i += 2;
                continue;
            }
            if (c == d.segment()) {
                components.add(current.toString());
                elements.add(components);
                segments.add(segment(elements, segments.size() + 1, raw.toString()));
                elements = new ArrayList<>();
                components = new ArrayList<>();
                current.setLength(0);
                raw.setLength(0);
                any = false;
                i++;
                // line breaks between segments are not data (many ERPs write one segment per line)
                while (i < n && (text.charAt(i) == '\r' || text.charAt(i) == '\n')) {
                    i++;
                }
                continue;
            }
            if (c == '\r' || c == '\n') {
                // EDIFACT data never contains raw line breaks; ERPs wrap segments or lines at will
                i++;
                continue;
            }
            raw.append(c);
            any = true;
            if (c == d.element()) {
                components.add(current.toString());
                elements.add(components);
                components = new ArrayList<>();
                current.setLength(0);
            } else if (c == d.component()) {
                components.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
            i++;
        }
        if (any && !raw.toString().isBlank()) {
            throw new ImportParser.FileRejected("Ostatni segment nie jest zakończony znakiem „" + d.segment() + "”.");
        }
        if (segments.isEmpty()) {
            throw new ImportParser.FileRejected("Plik EDIFACT nie zawiera segmentów.");
        }
        return segments;
    }

    private static Segment segment(List<List<String>> elements, int index, String raw) {
        List<String> head = elements.getFirst();
        String tag = head.getFirst().trim();
        if (!tag.matches("[A-Z]{3}")) {
            throw new ImportParser.FileRejected("Segment " + index + " ma nieprawidłowy znacznik „" + tag + "”.");
        }
        List<List<String>> data = new ArrayList<>();
        for (List<String> e : elements.subList(1, elements.size())) {
            data.add(List.copyOf(e));
        }
        return new Segment(tag, List.copyOf(data), index, raw);
    }
}
