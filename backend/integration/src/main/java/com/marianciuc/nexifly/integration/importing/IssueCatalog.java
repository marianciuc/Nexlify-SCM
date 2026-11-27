package com.marianciuc.nexifly.integration.importing;

import com.marianciuc.nexifly.integration.importing.ImportDtos.ImportRowIssue;
import com.marianciuc.nexifly.integration.importing.ImportDtos.IssueValue;
import java.util.List;

/** Human texts (Polish, as the UI) for row issue codes; the UI branches on {@code code}. */
public final class IssueCatalog {

    public static final String MISSING_SKU = "MISSING_SKU";
    public static final String DUPLICATE_SKU = "DUPLICATE_SKU";
    public static final String GTIN_INVALID = "GTIN_INVALID";
    public static final String PRICE_FORMAT = "PRICE_FORMAT";
    public static final String MOQ_FORMAT = "MOQ_FORMAT";
    public static final String WAREHOUSE_CODE = "WAREHOUSE_CODE";
    public static final String DOMAIN_UNAVAILABLE = "DOMAIN_UNAVAILABLE";
    // PRICE (note 24 §5.3)
    public static final String CURRENCY_UNSUPPORTED = "CURRENCY_UNSUPPORTED";
    public static final String PRICE_OFFER_UNKNOWN = "PRICE_OFFER_UNKNOWN";
    public static final String MARGIN_BELOW_MIN = "MARGIN_BELOW_MIN";
    public static final String CONTRACTOR_INVALID = "CONTRACTOR_INVALID";
    public static final String CONTRACTOR_UNKNOWN = "CONTRACTOR_UNKNOWN";
    public static final String DATE_FORMAT = "DATE_FORMAT";
    public static final String DATE_RANGE = "DATE_RANGE";
    public static final String PRICE_AGREEMENT_OVERLAP = "PRICE_AGREEMENT_OVERLAP";
    // LOCATION (note 24 §5.3)
    public static final String LOCATION_CODE_MISSING = "LOCATION_CODE_MISSING";
    public static final String LOCATION_DUPLICATE = "LOCATION_DUPLICATE";
    public static final String ADDRESS_INCOMPLETE = "ADDRESS_INCOMPLETE";
    public static final String POSTAL_CODE_INVALID = "POSTAL_CODE_INVALID";
    public static final String GEO_MISSING = "GEO_MISSING";
    public static final String GEO_INVALID = "GEO_INVALID";
    public static final String WINDOW_FORMAT = "WINDOW_FORMAT";
    public static final String FLAG_FORMAT = "FLAG_FORMAT";
    // EDIFACT ORDERS D96A (note 24 §5.4)
    public static final String EDI_MESSAGE_UNSUPPORTED = "EDI_MESSAGE_UNSUPPORTED";
    public static final String EDI_DOCUMENT_NUMBER_MISSING = "EDI_DOCUMENT_NUMBER_MISSING";
    public static final String EDI_DUPLICATE_ORDER = "EDI_DUPLICATE_ORDER";
    public static final String EDI_FUNCTION_UNSUPPORTED = "EDI_FUNCTION_UNSUPPORTED";
    public static final String EDI_DATE_INVALID = "EDI_DATE_INVALID";
    public static final String EDI_NO_LINES = "EDI_NO_LINES";
    public static final String EDI_QTY_INVALID = "EDI_QTY_INVALID";
    public static final String EDI_PRICE_INVALID = "EDI_PRICE_INVALID";
    public static final String EDI_PRODUCT_UNMAPPED = "EDI_PRODUCT_UNMAPPED";
    public static final String EDI_CONTROL_COUNT = "EDI_CONTROL_COUNT";

    private IssueCatalog() {
    }

    public record Texts(String message, String hint, String detail, String fix) {
    }

    /** @param arg value or extra argument (row number for duplicates) */
    public static Texts texts(String code, String sku, String value, String arg, String domainDetail) {
        return switch (code) {
            case MISSING_SKU -> new Texts("Brak SKU w wierszu", "Uzupełnij SKU",
                    "Wiersz nie ma identyfikatora SKU, więc nie można go powiązać z ofertą.",
                    "Uzupełnij SKU i zaimportuj ponownie.");
            case DUPLICATE_SKU -> new Texts("SKU powtórzone w wierszu " + arg, "Usuń duplikat",
                    "SKU " + sku + " występuje już w wierszu " + arg + " tego pliku.",
                    "Usuń powtórzony wiersz i zaimportuj ponownie.");
            case GTIN_INVALID -> new Texts("GTIN " + value + " ma nieprawidłową cyfrę kontrolną", "Popraw GTIN",
                    "Wartość „" + value + "” nie jest poprawnym kodem GTIN-8/12/13/14.",
                    "Popraw GTIN w pliku i zaimportuj ponownie.");
            case PRICE_FORMAT -> new Texts("„" + value + "” nie jest poprawną ceną", "Użyj formatu 17,20",
                    "Wartość „" + value + "” nie jest dodatnią liczbą z dwoma miejscami po przecinku.",
                    "Popraw cenę w pliku (np. 17,20) i zaimportuj ponownie.");
            case MOQ_FORMAT -> new Texts("MOQ „" + value + "” nie jest liczbą całkowitą", "Podaj liczbę całkowitą",
                    "Minimalna ilość zamówienia musi być dodatnią liczbą całkowitą.",
                    "Popraw MOQ w pliku i zaimportuj ponownie.");
            case WAREHOUSE_CODE -> new Texts("Nieprawidłowy kod magazynu „" + value + "”", "Użyj kodu np. WAW1",
                    "Kod magazynu może zawierać tylko wielkie litery, cyfry i myślnik (2–16 znaków).",
                    "Popraw kod magazynu i zaimportuj ponownie.");
            case CURRENCY_UNSUPPORTED -> new Texts("Waluta „" + value + "” nie jest obsługiwana", "Użyj PLN",
                    "Ceny ofert są prowadzone w PLN; wiersz w walucie „" + value + "” nie może zmienić ceny.",
                    "Przelicz cenę na PLN albo usuń kolumnę waluty i zaimportuj ponownie.");
            case PRICE_OFFER_UNKNOWN -> new Texts("Brak oferty o SKU " + sku, "Najpierw zaimportuj ofertę",
                    domainDetail == null ? "Cennik aktualizuje tylko istniejące oferty; SKU " + sku
                            + " nie ma oferty tej firmy." : domainDetail,
                    "Dodaj ofertę (import OFFERS lub katalog) albo popraw SKU i zaimportuj ponownie.");
            case MARGIN_BELOW_MIN -> new Texts("Cena poniżej minimalnej marży", "Podnieś cenę",
                    "Nowa cena oferty " + sku + " daje marżę poniżej minimum platformy"
                            + (domainDetail == null ? "." : "; najniższa dopuszczalna cena to " + domainDetail + " zł."),
                    "Podnieś cenę w cenniku i zaimportuj ponownie.");
            case CONTRACTOR_INVALID -> new Texts("„" + value + "” nie jest poprawnym NIP", "Popraw NIP kontrahenta",
                    "Suma kontrolna NIP kontrahenta jest nieprawidłowa.",
                    "Popraw NIP w kolumnie kontrahenta i zaimportuj ponownie.");
            case CONTRACTOR_UNKNOWN -> new Texts("Nieznany kontrahent", "Sprawdź NIP kontrahenta",
                    domainDetail == null ? "Kontrahent wiersza nie jest firmą zarejestrowaną w Nexlify." : domainDetail,
                    "Popraw NIP kontrahenta albo poproś go o rejestrację i zaimportuj ponownie.");
            case DATE_FORMAT -> new Texts("„" + value + "” nie jest datą", "Użyj formatu 31.12.2026",
                    "Data musi mieć format dd.MM.rrrr albo rrrr-MM-dd.",
                    "Popraw datę i zaimportuj ponownie.");
            case DATE_RANGE -> new Texts("Data „do” jest wcześniejsza niż „od”", "Popraw okres obowiązywania",
                    "Cena umowna kończy się (" + value + ") przed datą rozpoczęcia.",
                    "Popraw daty i zaimportuj ponownie.");
            case PRICE_AGREEMENT_OVERLAP -> new Texts("Cena umowna nakłada się na istniejącą", "Zmień okres",
                    domainDetail == null ? "Dla tego kontrahenta i oferty obowiązuje już inna cena w tym okresie."
                            : domainDetail,
                    "Zmień daty od/do albo zakończ poprzednią umowę i zaimportuj ponownie.");
            case LOCATION_CODE_MISSING -> new Texts("Brak kodu adresu w wierszu", "Uzupełnij kod adresu",
                    "Wiersz nie ma kodu adresu (np. GLN lub symbolu z ERP), więc nie można go powiązać z lokalizacją.",
                    "Uzupełnij kod adresu i zaimportuj ponownie.");
            case LOCATION_DUPLICATE -> new Texts("Kod adresu powtórzony w wierszu " + arg, "Usuń duplikat",
                    "Kod adresu " + sku + " występuje już w wierszu " + arg + " tego pliku.",
                    "Usuń powtórzony wiersz i zaimportuj ponownie.");
            case ADDRESS_INCOMPLETE -> new Texts("Brak pola „" + value + "”", "Uzupełnij adres",
                    "Lokalizacja wymaga nazwy, ulicy, kodu pocztowego i miasta; pole „" + value + "” jest puste.",
                    "Uzupełnij adres i zaimportuj ponownie.");
            case POSTAL_CODE_INVALID -> new Texts("„" + value + "” nie jest kodem pocztowym", "Użyj formatu 00-950",
                    "Kod pocztowy musi mieć format NN-NNN.",
                    "Popraw kod pocztowy i zaimportuj ponownie.");
            case GEO_MISSING -> new Texts("Brak współrzędnych lokalizacji", "Dodaj szerokość i długość",
                    "Bez współrzędnych (szerokość/długość geograficzna) nie można zaplanować dostawy do lokalizacji.",
                    "Uzupełnij kolumny szerokosc i dlugosc (np. 52,2297 i 21,0122) i zaimportuj ponownie.");
            case GEO_INVALID -> new Texts("„" + value + "” nie jest poprawną współrzędną", "Popraw współrzędne",
                    "Szerokość musi mieścić się w zakresie −90…90, długość w zakresie −180…180.",
                    "Popraw współrzędne i zaimportuj ponownie.");
            case WINDOW_FORMAT -> new Texts("„" + value + "” nie jest oknem dostaw", "Użyj formatu 08:00-16:00",
                    "Okno przyjęć musi mieć postać GG:MM-GG:MM.",
                    "Popraw okno dostaw i zaimportuj ponownie.");
            case FLAG_FORMAT -> new Texts("„" + value + "” nie jest wartością tak/nie", "Użyj tak lub nie",
                    "Pole przyjmuje wartości tak/nie (również 1/0, true/false).",
                    "Popraw wartość i zaimportuj ponownie.");
            case EDI_MESSAGE_UNSUPPORTED -> new Texts("Komunikat " + value + " nie jest obsługiwany",
                    "Wyślij ORDERS D96A",
                    "Obsługiwany jest wyłącznie komunikat EDIFACT ORDERS w wersji D:96A; otrzymano " + value + ".",
                    "Wyślij zamówienie jako ORDERS D:96A:UN.");
            case EDI_DOCUMENT_NUMBER_MISSING -> new Texts("Brak numeru zamówienia (BGM)", "Uzupełnij segment BGM",
                    "Komunikat ORDERS nie ma segmentu BGM z numerem dokumentu, więc nie można go zidentyfikować.",
                    "Dodaj BGM+220+<numer>+9 i wyślij ponownie.");
            case EDI_DUPLICATE_ORDER -> new Texts("Zamówienie powtórzone w komunikacie " + arg, "Usuń duplikat",
                    "Numer zamówienia " + sku + " występuje już w komunikacie " + arg + " tej wymiany.",
                    "Usuń powtórzony komunikat i wyślij ponownie.");
            case EDI_FUNCTION_UNSUPPORTED -> new Texts("Funkcja komunikatu „" + value + "” nie jest obsługiwana",
                    "Wyślij oryginał (9)",
                    "Import przyjmuje tylko nowe zamówienia (BGM 1225 = 9); anulowanie i zmiany wymagają ORDCHG.",
                    "Wyślij zamówienie z funkcją 9 albo anuluj je w Nexlify.");
            case EDI_DATE_INVALID -> new Texts("Nieprawidłowa data „" + value + "”", "Użyj formatu 102 (CCYYMMDD)",
                    "Segment DTM ma datę, której nie można odczytać (obsługiwane formaty 102 i 203).",
                    "Popraw datę i wyślij ponownie.");
            case EDI_NO_LINES -> new Texts("Zamówienie bez pozycji", "Dodaj segmenty LIN",
                    "Komunikat ORDERS nie zawiera żadnej pozycji LIN.",
                    "Dodaj pozycje i wyślij ponownie.");
            case EDI_QTY_INVALID -> new Texts("Nieprawidłowa ilość „" + value + "” w pozycji " + arg,
                    "Podaj QTY+21 > 0",
                    "Pozycja " + arg + " musi mieć segment QTY+21 z dodatnią liczbą całkowitą.",
                    "Popraw ilość i wyślij ponownie.");
            case EDI_PRICE_INVALID -> new Texts("Nieprawidłowa cena „" + value + "” w pozycji " + arg,
                    "Użyj PRI+AAA:17.20",
                    "Cena netto pozycji " + arg + " nie jest dodatnią liczbą.",
                    "Popraw cenę lub usuń segment PRI i wyślij ponownie.");
            case EDI_PRODUCT_UNMAPPED -> new Texts("GTIN " + value + " nie jest powiązany z ofertą",
                    "Powiąż GTIN z ofertą",
                    "Pozycja " + arg + " wskazuje GTIN " + value + ", którego połączenie nie mapuje na ofertę Nexlify.",
                    "Dodaj mapowanie GTIN → oferta dla tego połączenia albo podaj ID oferty w PIA i wyślij ponownie.");
            case EDI_CONTROL_COUNT -> new Texts("Niezgodna suma kontrolna " + value, "Sprawdź UNT/CNT",
                    "Licznik kontrolny " + value + " nie zgadza się z treścią komunikatu (" + arg + ").",
                    "Wygeneruj komunikat ponownie w ERP i wyślij go jeszcze raz.");
            case DOMAIN_UNAVAILABLE -> new Texts("Usługa katalogu jest niedostępna", "Ponów import później",
                    domainDetail == null ? "Usługa domenowa nie odpowiedziała po kilku próbach." : domainDetail,
                    "Wiersz nie został zapisany. Ponów import, gdy usługa będzie dostępna.");
            default -> new Texts(domainDetail == null ? code : domainDetail, "Popraw dane i zaimportuj ponownie",
                    domainDetail == null ? "Usługa domenowa odrzuciła wiersz (" + code + ")." : domainDetail,
                    "Popraw wiersz i zaimportuj ponownie.");
        };
    }

    public static ImportRowIssue issue(int row, String sku, String code, String column, String message, String detail,
                                       boolean dryRun, List<IssueValue> values) {
        Texts t = texts(code, sku, null, null, detail);
        String fix = t.fix() + (dryRun ? "" : " Pozostałe wiersze zostały już zapisane.");
        return new ImportRowIssue(row, sku == null ? "" : sku, code, column == null ? "" : column,
                message != null ? message : t.message(), t.hint(), detail != null ? detail : t.detail(), fix, values);
    }
}
