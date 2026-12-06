package com.marianciuc.nexifly.inventory.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.inventory.documents.StockRefs.ProductInfo;

class StockRefsMatchTest {

    static ProductInfo p(String sku, String name, String gtin) {
        return new ProductInfo(UUID.randomUUID(), sku, name, gtin, "szt", "szt.", BigDecimal.ZERO);
    }

    @Test
    void gtinDecidesFirst() {
        ProductInfo a = p("A", "Śruba", "5901234123457");
        ProductInfo b = p("B", "Nakrętka", null);
        assertThat(StockRefs.match(List.of(a, b), " 5901234123457 ", "Nakrętka", "B")).contains(a);
    }

    @Test
    void skuComesBeforeName() {
        ProductInfo a = p("NK-1", "Śruba", null);
        ProductInfo b = p("X", "nk-1", null);
        assertThat(StockRefs.match(List.of(a, b), null, "ignored", "Nk-1")).contains(a);
        assertThat(StockRefs.match(List.of(a, b), null, "NK-1", null)).contains(a);
    }

    @Test
    void nameIsNormalised() {
        ProductInfo a = p("A", "Folia  stretch 23 µm", null);
        assertThat(StockRefs.match(List.of(a), null, "  folia stretch   23 µm ", "")).contains(a);
    }

    @Test
    void noHitIsEmpty() {
        assertThat(StockRefs.match(List.of(p("A", "Śruba", "5901234123457")), "0000000000000", "Inny", "Inny"))
                .isEmpty();
        assertThat(StockRefs.match(List.of(p("A", "Śruba", null)), null, "", null)).isEmpty();
    }

    @Test
    void severalHitsAtTheDecidingStepAreAmbiguous() {
        String gtin = "5901234123457";
        assertThatThrownBy(() -> StockRefs.match(List.of(p("A", "x", gtin), p("B", "y", gtin)), gtin, "x", "x"))
                .isInstanceOf(ConflictException.class).hasMessageContaining("GTIN");
        assertThatThrownBy(() -> StockRefs.match(List.of(p("A", "Same", null), p("B", "same", null)), null, "SAME", null))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void earlierStepWinsOverAmbiguityLater() {
        ProductInfo byGtin = p("A", "Same", "5901234123457");
        assertThat(StockRefs.match(List.of(byGtin, p("B", "Same", null), p("C", "same", null)), "5901234123457",
                "Same", null)).contains(byGtin);
    }
}
