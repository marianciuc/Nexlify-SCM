package com.marianciuc.nexifly.inventory.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.inventory.product.ProductUnitRepository.UnitRow;
import com.marianciuc.nexifly.inventory.product.UnitService.Converted;

/** Ruling 8 on a product with base unit szt and a carton of 12. */
class UnitConversionTest {

    record Row(String getCode, String getLabel) implements UnitRow {
    }

    final UUID id = UUID.randomUUID();
    final ProductUnitRepository repo = mock(ProductUnitRepository.class);
    UnitService service;
    Product product;

    @BeforeEach
    void setUp() {
        when(repo.dictionary()).thenReturn(List.of(new Row("szt", "szt."), new Row("opak", "opak."),
                new Row("karton", "karton"), new Row("paleta", "paleta")));
        when(repo.findByProductIdOrderByUnitCode(id)).thenReturn(List.of(new ProductUnit(id, "karton", 12, null)));
        service = new UnitService(repo, mock(ProductService.class));
        product = new Product();
        product.setId(id);
        product.setBaseUnit("szt");
    }

    @Test
    void additionalUnitIsConvertedWithQuantityAndPrice() {
        Converted c = service.toBase(product, "karton", 3, new BigDecimal("24.00"));
        assertThat(c.baseQuantity()).isEqualTo(36);
        assertThat(c.basePrice()).isEqualByComparingTo("2.0000");
        assertThat(c.enteredQuantity()).isEqualTo(3);
        assertThat(c.enteredUnit()).isEqualTo("karton");
    }

    @Test
    void additionalUnitLabelAndCaseAreAccepted() {
        assertThat(service.toBase(product, " Karton ", 1, BigDecimal.ONE).baseQuantity()).isEqualTo(12);
    }

    @Test
    void blankAndBaseUnitAreAlreadyBase() {
        for (String text : new String[]{"", null, "  ", "szt", "szt.", "SZT."}) {
            Converted c = service.toBase(product, text, 5, new BigDecimal("2"));
            assertThat(c.baseQuantity()).as("[%s]", text).isEqualTo(5);
            assertThat(c.basePrice()).isEqualByComparingTo("2");
            assertThat(c.enteredQuantity()).isNull();
            assertThat(c.enteredUnit()).isNull();
        }
    }

    @Test
    void offerUnitTextOfPublishedProductIsBase() {
        Converted c = service.toBase(id, "szt", "opak.", "opak.", 5, BigDecimal.TEN);
        assertThat(c.baseQuantity()).isEqualTo(5);
        assertThat(c.enteredUnit()).isNull();
    }

    @Test
    void dictionaryUnitNotConfiguredForTheProductIsRejected() {
        assertThatThrownBy(() -> service.toBase(product, "paleta", 1, BigDecimal.ONE))
                .isInstanceOfSatisfying(ValidationException.class,
                        e -> assertThat(e.getCode()).isEqualTo("UNIT_CONVERSION_INVALID"));
    }

    @Test
    void freeTextIsTreatedAsBase() {
        Converted c = service.toBase(product, "rolka", 5, BigDecimal.ONE);
        assertThat(c.baseQuantity()).isEqualTo(5);
        assertThat(c.enteredUnit()).isNull();
    }

    @Test
    void overflowOfTheBaseQuantityIsRejected() {
        assertThatThrownBy(() -> service.toBase(product, "karton", 200_000_000, BigDecimal.ONE))
                .isInstanceOfSatisfying(ValidationException.class,
                        e -> assertThat(e.getCode()).isEqualTo("UNIT_CONVERSION_INVALID"));
    }

    @Test
    void basePriceRoundsHalfUpToFourDecimals() {
        assertThat(service.toBase(product, "karton", 1, new BigDecimal("10")).basePrice())
                .isEqualByComparingTo("0.8333");
    }

    @Test
    void missingPriceStaysMissing() {
        assertThat(service.toBase(product, "karton", 1, null).basePrice()).isNull();
    }
}
