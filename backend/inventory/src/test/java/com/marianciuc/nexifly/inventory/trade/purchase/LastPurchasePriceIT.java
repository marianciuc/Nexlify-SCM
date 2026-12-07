package com.marianciuc.nexifly.inventory.trade.purchase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import java.math.BigDecimal;
import java.util.UUID;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@Tag("integration")
class LastPurchasePriceIT extends PurchaseOrderItBase {

    @Autowired
    LastPurchasePrice lastPrice;

    @Test
    void supplierOwnLastPriceWins() throws Exception {
        String p = product("LP-1");
        String other = supplier("");
        purchaseFact(p, supplier, 10, "20.00", false, 5); // 2.0000 per unit, older
        purchaseFact(p, other, 10, "50.00", false, 1);    // 5.0000, newer but of another supplier
        assertThat(lastPrice.find(company, UUID.fromString(supplier), UUID.fromString(p)))
                .contains(new BigDecimal("2.0000"));
        purchaseFact(p, supplier, 4, "9.00", false, 2); // 2.2500, the supplier's latest
        assertThat(lastPrice.find(company, UUID.fromString(supplier), UUID.fromString(p)))
                .contains(new BigDecimal("2.2500"));
        String id = draft(line(p, 2, "null"));
        get(id, ADMIN).andExpect(jsonPath("$.lines[0].netPrice").value(2.25)).andExpect(jsonPath("$.lines[0].lineNet").value(4.5));
    }

    @Test
    void otherSupplierPriceIsFallback() throws Exception {
        String p = product("LP-2");
        String other = supplier("");
        purchaseFact(p, other, 3, "10.00", false, 9);
        purchaseFact(p, other, 3, "12.00", false, 3); // 4.0000, the latest of any supplier
        assertThat(lastPrice.find(company, UUID.fromString(supplier), UUID.fromString(p)))
                .contains(new BigDecimal("4.0000"));
        // another company's history is not visible
        assertThat(lastPrice.find(UUID.randomUUID(), UUID.fromString(supplier), UUID.fromString(p))).isEmpty();
    }

    @Test
    void reversedFactsAreIgnored() throws Exception {
        String p = product("LP-3");
        purchaseFact(p, supplier, 10, "30.00", false, 8);
        purchaseFact(p, supplier, 10, "90.00", true, 1);
        assertThat(lastPrice.find(company, UUID.fromString(supplier), UUID.fromString(p)))
                .contains(new BigDecimal("3.0000"));
    }

    @Test
    void noHistoryLeavesPriceNull() throws Exception {
        String p = product("LP-4");
        assertThat(lastPrice.find(company, UUID.fromString(supplier), UUID.fromString(p))).isEmpty();
        purchaseFact(p, supplier, 0, "5.00", false, 1); // zero quantity: never divided by
        assertThat(lastPrice.find(company, UUID.fromString(supplier), UUID.fromString(p))).isEmpty();
        String id = draft(line(p, 2, "null"));
        get(id, ADMIN).andExpect(jsonPath("$.lines[0].netPrice").doesNotExist())
                .andExpect(jsonPath("$.lines[0].lineNet").doesNotExist());
    }

    @Test
    void cartonLineGetsBasePriceTimesFactor() throws Exception {
        String p = product("LP-5");
        carton(p, 12);
        purchaseFact(p, supplier, 100, "150.00", false, 1); // 1.5000 per base unit
        String id = draft(line(p, "karton", 2, "null"));
        get(id, ADMIN).andExpect(jsonPath("$.lines[0].baseQuantity").value(24))
                .andExpect(jsonPath("$.lines[0].netPrice").value(18.0))
                .andExpect(jsonPath("$.lines[0].lineNet").value(36.0));
        // a typed price is kept as typed
        String typed = draft(line(p, "karton", 1, "20"));
        get(typed, ADMIN).andExpect(jsonPath("$.lines[0].netPrice").value(20.0));
    }
}
