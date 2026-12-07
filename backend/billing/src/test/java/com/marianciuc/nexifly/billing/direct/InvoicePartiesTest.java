package com.marianciuc.nexifly.billing.direct;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.ValidationException;
import org.junit.jupiter.api.Test;

/** {@link InvoiceParties}: field-level checks of the party data an FA(3) document needs, before a number is taken. */
class InvoicePartiesTest {

    @Test
    void completeProfilesPass() {
        assertThatCode(() -> InvoiceParties.checkSeller("Agro-Pol", "PL 712-290-34-51", "ul. Zemborzycka 112", null, "pl"))
                .doesNotThrowAnyException();
        assertThatCode(() -> InvoiceParties.checkSeller("Agro-Pol", "7122903451", " ", "ul. Długa 1, Lublin", null))
                .doesNotThrowAnyException();
        assertThatCode(() -> InvoiceParties.checkBuyer("Hurtownia", null, "de")).doesNotThrowAnyException();
        assertThatCode(() -> InvoiceParties.checkBuyer("Hurtownia", "5833012343", " ")).doesNotThrowAnyException();
    }

    @Test
    void sellerGapsAreNamedFieldByField() {
        assertThatThrownBy(() -> InvoiceParties.checkSeller(" ", "7122903452", null, " ", "ZZ"))
                .isInstanceOfSatisfying(ValidationException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("INVOICE_SELLER_DATA_INVALID");
                    assertThat(e.getErrors()).extracting(FieldViolation::field)
                            .containsExactly("seller.name", "seller.nip", "seller.street", "seller.country");
                    assertThat(e.getErrors()).allSatisfy(v -> assertThat(v.code()).isEqualTo("INVOICE_SELLER_DATA_INVALID"));
                });
        assertThatThrownBy(() -> InvoiceParties.checkSeller("Agro-Pol", null, "ul. A 1", null, "PL"))
                .isInstanceOfSatisfying(ValidationException.class, e -> assertThat(e.getErrors())
                        .singleElement().satisfies(v -> {
                            assertThat(v.field()).isEqualTo("seller.nip");
                            assertThat(v.message()).contains("no NIP");
                        }));
    }

    @Test
    void buyerGapsAreNamedFieldByField() {
        assertThatThrownBy(() -> InvoiceParties.checkBuyer(null, "0123456789", "zz"))
                .isInstanceOfSatisfying(ValidationException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("INVOICE_BUYER_DATA_INVALID");
                    assertThat(e.getErrors()).extracting(FieldViolation::field)
                            .containsExactly("buyer.name", "buyer.nip", "buyer.country");
                });
    }

    @Test
    void nipCheckDigit() {
        assertThat(InvoiceParties.validNip("7122903451")).isTrue();
        assertThat(InvoiceParties.validNip("5833012343")).isTrue();
        assertThat(InvoiceParties.validNip("7122903452")).isFalse(); // wrong check digit
        assertThat(InvoiceParties.validNip("1000000000")).isFalse(); // TNrNIP: no "00" in places 2–3
        assertThat(InvoiceParties.validNip("712290345")).isFalse();
        assertThat(InvoiceParties.validNip(null)).isFalse();
    }
}
