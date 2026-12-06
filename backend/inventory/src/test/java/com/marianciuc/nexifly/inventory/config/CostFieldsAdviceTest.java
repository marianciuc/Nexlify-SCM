package com.marianciuc.nexifly.inventory.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.marianciuc.nexifly.inventory.common.JsonText;

import tools.jackson.databind.JsonNode;

/** I1: money fields of the line views are cut for a role without 💰 (the advice strips with this set). */
class CostFieldsAdviceTest {

    @ParameterizedTest
    @ValueSource(strings = {"enteredPrice", "valueDiff", "allocated", "price", "value", "unitCost", "costs"})
    void costKeyIsRemovedFromNestedLines(String key) throws Exception {
        JsonNode tree = JsonText.mapper().readTree(
                "{\"lines\":[{\"id\":\"l1\",\"quantity\":3,\"" + key + "\":\"1.50\"}],\"" + key + "\":\"2.00\"}");
        CostFieldsAdvice.strip(tree, true);
        assertThat(tree.has(key)).as("top level " + key).isFalse();
        assertThat(tree.get("lines").get(0).has(key)).as("line " + key).isFalse();
        assertThat(tree.get("lines").get(0).get("quantity").asInt()).isEqualTo(3);
    }

    @ParameterizedTest
    @ValueSource(strings = {"enteredPrice", "valueDiff", "allocated"})
    void theNewKeysAreCostKeysOutsideStockPaths(String key) throws Exception {
        JsonNode tree = JsonText.mapper().readTree("{\"" + key + "\":\"1.50\",\"name\":\"x\"}");
        CostFieldsAdvice.strip(tree, false);
        assertThat(tree.has(key)).isFalse();
        assertThat(tree.has("name")).isTrue();
    }
}
