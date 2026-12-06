package com.marianciuc.nexifly.inventory.mixup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.marianciuc.nexifly.inventory.location.LocationItBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * The stocktake rule over PRESENT features only: products without group, brand and GTIN, lying in the warehouse's
 * default location, are paired by name (and cost); an unrelated name never is.
 */
class MixupSimilarityIT extends LocationItBase {

    UUID x;
    UUID y;
    String stocktakeId;
    String lineX;
    String lineY;

    @BeforeEach
    void stock() throws Exception {
        newCompany(true);
        x = product("SIM-1");
        y = product("SIM-2");
    }

    /** Both products into the default location (no location given), a stocktake counting X short and Y over. */
    void stocktake(String nameX, String nameY, String costY) throws Exception {
        jdbc.update("UPDATE products SET name = ? WHERE id = ?", nameX, x);
        jdbc.update("UPDATE products SET name = ? WHERE id = ?", nameY, y);
        receive(x, "BX", 10, null);
        receive(y, "BY", 3, null);
        jdbc.update("UPDATE batches SET unit_cost = ? WHERE offer_id = ?", new java.math.BigDecimal(costY), y);
        JsonNode sheet = call(owner(post("/api/v1/inventory/stocktakes")).content(
                "{\"warehouseCode\":\"%s\",\"blind\":true,\"counterName\":\"Ewa\"}".formatted(whCode)), status().isOk());
        stocktakeId = sheet.get("id").asString();
        lineX = StocktakeMixupIT.lineId(sheet, "BX");
        lineY = StocktakeMixupIT.lineId(sheet, "BY");
        call(owner(put("/api/v1/inventory/stocktakes/{id}/counts", stocktakeId)).content(
                "{\"counts\":{\"%s\":6,\"%s\":8}}".formatted(lineX, lineY)), status().isOk()); // X -4, Y +5
    }

    JsonNode hints() throws Exception {
        return call(owner(get("/api/v1/inventory/stocktakes/{id}/mixup-hints", stocktakeId)), status().isOk());
    }

    @Test
    void lookAlikesWithoutGroupBrandGtinInTheDefaultLocationAreHinted() throws Exception {
        stocktake("Taśma pakowa 48 mm brązowa", "Taśma pakowa 48 mm przezroczysta", "2.10");
        JsonNode list = hints();
        assertThat(list).hasSize(1);
        assertThat(list.get(0).get("shortageProductId").asString()).isEqualTo(x.toString());
        assertThat(list.get(0).get("surplusProductId").asString()).isEqualTo(y.toString());
        assertThat(list.get(0).get("score").asDouble()).isGreaterThanOrEqualTo(0.5);
    }

    @Test
    void unrelatedNamesInTheSameDefaultLocationWithTheSameCostAreNotHinted() throws Exception {
        stocktake("Taśma pakowa 48 mm brązowa", "Rękawice nitrylowe zimowe", "2.00");
        assertThat(hints()).isEmpty();
    }

    @Test
    void theNameFloorHoldsEvenWhenEverythingElseMatches() throws Exception {
        stocktake("Taśma pakowa 48 mm brązowa", "Rękawice nitrylowe zimowe", "2.00");
        jdbc.update("UPDATE products SET group_name = 'G', brand = 'B', gtin = '59012340000011' WHERE id = ?", x);
        jdbc.update("UPDATE products SET group_name = 'G', brand = 'B', gtin = '59012340000028' WHERE id = ?", y);
        assertThat(hints()).isEmpty();
    }
}
