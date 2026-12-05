package com.marianciuc.nexifly.logistic.routing;

import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

/** Offline geocoder of the demo stand: city centres, diacritics and case ignored. */
class GazetteerTest {

    private final Gazetteer gazetteer = new Gazetteer();

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
            "ul. Gdańska 14, 70-660 Szczecin; 53.4285; 14.5528",
            "ŁÓDŹ; 51.7592; 19.4560",
            "Kraków, Rynek Główny 1; 50.0647; 19.9450",
            "ul. Długa 5, 65-001 Zielona Góra; 51.9356; 15.5062",
            "Magazyn Gorzów Wielkopolski, hala 2; 52.7368; 15.2288",
            "Plac Zamkowy, Warszawa; 52.2297; 21.0122"})
    void geocodesCities(String text, double lat, double lng) {
        assertThat(gazetteer.geocode(text)).contains(new GeoPoint(lat, lng));
    }

    @Test
    @DisplayName("unknown places, null and blank input give no point")
    void unknown() {
        assertThat(gazetteer.geocode(null)).isEmpty();
        assertThat(gazetteer.geocode("  ")).isEmpty();
        assertThat(gazetteer.geocode("10 Downing Street, London")).isEmpty();
    }

    @Test
    @DisplayName("the longest contained city name wins (`zielona gora` over shorter names)")
    void longestNameWins() {
        assertThat(gazetteer.geocode("dostawa do zielona gora i okolice"))
                .contains(new GeoPoint(51.9356, 15.5062));
    }

    @Test
    @DisplayName("cityOf: city after the postal code, else the last comma-separated part")
    void cityOf() {
        assertThat(Gazetteer.cityOf("ul. Fabryczna 1, 72-010 Police")).contains("Police");
        assertThat(Gazetteer.cityOf("ul. Fabryczna 1,  Stargard ")).contains("Stargard");
        assertThat(Gazetteer.cityOf("Gryfino")).contains("Gryfino");
        assertThat(Gazetteer.cityOf(null)).isEqualTo(Optional.empty());
        assertThat(Gazetteer.cityOf("")).isEmpty();
        assertThat(Gazetteer.normalize("  Łódź   Kaliska ")).isEqualTo("lodz kaliska");
        assertThat(Gazetteer.POLAND_CENTRE.lat()).isBetween(49.0, 55.0);
    }
}
