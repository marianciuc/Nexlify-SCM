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
