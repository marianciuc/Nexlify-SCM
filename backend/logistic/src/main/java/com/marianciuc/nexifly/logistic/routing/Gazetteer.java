package com.marianciuc.nexifly.logistic.routing;

import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/**
 * Offline geocoder for the demo stand: city centres of Polish cities (open-source GraphHopper has no geocoder and the
 * stand makes no calls to external services). Street-level precision is out of scope — the pin lands on the city
 * centre and the planner can correct coordinates by hand (DLG-409).
 */
@Component
public class Gazetteer {

    private static final Pattern POSTAL_CITY = Pattern.compile("\\d{2}-\\d{3}\\s+([^,]+)");
    private static final Map<String, GeoPoint> CITIES = new LinkedHashMap<>();

    static {
        put("warszawa", 52.2297, 21.0122);
        put("krakow", 50.0647, 19.9450);
        put("lodz", 51.7592, 19.4560);
        put("wroclaw", 51.1079, 17.0385);
        put("poznan", 52.4064, 16.9252);
        put("gdansk", 54.3520, 18.6466);
        put("szczecin", 53.4285, 14.5528);
        put("bydgoszcz", 53.1235, 18.0084);
        put("lublin", 51.2465, 22.5684);
        put("bialystok", 53.1325, 23.1688);
        put("katowice", 50.2649, 19.0238);
        put("gdynia", 54.5189, 18.5305);
        put("czestochowa", 50.8118, 19.1203);
        put("radom", 51.4027, 21.1471);
        put("torun", 53.0138, 18.5984);
        put("sosnowiec", 50.2863, 19.1041);
        put("kielce", 50.8661, 20.6286);
        put("rzeszow", 50.0412, 21.9991);
        put("gliwice", 50.2945, 18.6714);
        put("olsztyn", 53.7784, 20.4801);
        put("opole", 50.6751, 17.9213);
        put("zielona gora", 51.9356, 15.5062);
        put("gorzow wielkopolski", 52.7368, 15.2288);
        put("kutno", 52.2306, 19.3641);
        put("piotrkow trybunalski", 51.4054, 19.7031);
        put("grodzisk mazowiecki", 52.1094, 20.6311);
        put("pruszkow", 52.1706, 20.8119);
        put("police", 53.5521, 14.5718);
        put("gryfino", 53.2525, 14.4883);
        put("goleniow", 53.5640, 14.8279);
        put("stargard", 53.3367, 15.0499);
        put("koszalin", 54.1944, 16.1722);
        put("plock", 52.5463, 19.7065);
        put("elblag", 54.1561, 19.4045);
        put("legnica", 51.2070, 16.1619);
        put("kalisz", 51.7611, 18.0910);
        put("tarnow", 50.0121, 20.9858);
        put("nowy sacz", 49.6174, 20.7153);
        put("siedlce", 52.1676, 22.2902);
        put("pila", 53.1510, 16.7380);
    }

    private static void put(String name, double lat, double lng) {
        CITIES.put(name, new GeoPoint(lat, lng));
    }

    public static final GeoPoint POLAND_CENTRE = new GeoPoint(52.0693, 19.4803);

    /** Geocodes a free-text address or city (diacritics and case ignored). */
    public Optional<GeoPoint> geocode(String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        String normalized = normalize(text);
        String city = cityOf(text).map(Gazetteer::normalize).orElse(null);
        if (city != null && CITIES.containsKey(city)) {
            return Optional.of(CITIES.get(city));
        }
        // Longest city name contained in the text wins (`zielona gora` before `gora`).
        return CITIES.entrySet().stream()
                .filter(e -> normalized.contains(e.getKey()))
                .max((a, b) -> Integer.compare(a.getKey().length(), b.getKey().length()))
                .map(Map.Entry::getValue);
    }

    /** City from `ul. Gdańska 14, 70-660 Szczecin` or the last comma-separated part. */
    public static Optional<String> cityOf(String address) {
        if (address == null || address.isBlank()) {
            return Optional.empty();
        }
        Matcher m = POSTAL_CITY.matcher(address);
        if (m.find()) {
            return Optional.of(m.group(1).trim());
        }
        String[] parts = address.split(",");
        return Optional.of(parts[parts.length - 1].trim());
    }

    static String normalize(String s) {
        String n = Normalizer.normalize(s.toLowerCase(Locale.ROOT).replace('ł', 'l'), Normalizer.Form.NFD);
        return n.replaceAll("\\p{M}", "").replaceAll("\\s+", " ").trim();
    }
}
