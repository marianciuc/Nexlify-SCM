package com.marianciuc.nexifly.inventory.trade.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.inventory.common.TradePriceVisibility;

import tools.jackson.databind.JsonNode;

/** A warehouse operator sees quantities, availability and status of a sales order, never a price or a cost. */
@Tag("integration")
class SalesOperatorVisibilityIT extends SalesIssueItBase {

    static final Set<String> FORBIDDEN_EXTRA = Set.of("price", "value", "unitCost", "marginPct", "belowCost");

    /** Every key of the tree (any depth) that an operator must not see. */
    static List<String> leaks(JsonNode node, String path) {
        List<String> out = new ArrayList<>();
        if (node.isObject()) {
            for (String key : node.propertyNames()) {
                if (TradePriceVisibility.TRADE_PRICE_KEYS.contains(key) || FORBIDDEN_EXTRA.contains(key)) {
                    out.add(path + "." + key);
                }
                out.addAll(leaks(node.get(key), path + "." + key));
            }
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                out.addAll(leaks(node.get(i), path + "[" + i + "]"));
            }
        }
        return out;
    }

    JsonNode read(String url, String roles) throws Exception {
        return tree(mvc.perform(as(get(url), company, roles, "")).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString());
    }

    @Test
    void operatorGetsSalesOrderWithoutAnyPrice() throws Exception {
        String p = product("VI-1", "10.0");
        batch(p, 20, "B1", null, "3.00");
        String order = confirmed(line(p, null, 10, "10.00", "5"));
        String doc = issued(order);
        postDraft(doc, 4);
        String draft = issued(order); // a second, unposted WZ draft

        JsonNode view = read(SO + "/" + order, OPERATOR);
        assertThat(leaks(view, "order")).isEmpty();
        assertThat(view.get("status").asString()).isEqualTo("PARTIALLY_ISSUED");
        JsonNode line = view.get("lines").get(0);
        assertThat(line.get("quantity").asInt()).isEqualTo(10);
        assertThat(line.get("issuedBase").asInt()).isEqualTo(4);
        assertThat(line.get("availableNow").asInt()).isEqualTo(16);
        assertThat(line.has("shortage")).isTrue();
        assertThat(view.get("documents")).isNotEmpty();

        assertThat(leaks(read(SO, OPERATOR), "list")).isEmpty();
        assertThat(read(SO, OPERATOR).get("content")).isNotEmpty();
        JsonNode draftView = read(DOCS + "/" + draft, OPERATOR);
        assertThat(leaks(draftView, "draft")).isEmpty();
        assertThat(draftView.get("status").asString()).isEqualTo("DRAFT");
        assertThat(draftView.get("lines").get(0).get("quantity").asInt()).isEqualTo(6);
        assertThat(leaks(read(DOCS + "/" + doc, OPERATOR), "posted")).isEmpty();
        JsonNode product = read("/api/v1/inventory/products/" + p, OPERATOR);
        assertThat(leaks(product, "product")).isEmpty();
        assertThat(product.has("sku")).isTrue();
        JsonNode movements = read("/api/v1/inventory/products/" + p + "/movements", OPERATOR);
        assertThat(leaks(movements, "movements")).isEmpty();
        assertThat(movements.get("content")).isNotEmpty();
    }

    @Test
    void supervisorSeesPricesAndCost() throws Exception {
        String p = product("VI-2", "10.0");
        batch(p, 20, "B1", null, "3.00");
        String order = confirmed(line(p, null, 10, "10.00", "null"));
        postDraft(issued(order), 4);

        JsonNode line = read(SO + "/" + order, SUPERVISOR).get("lines").get(0);
        assertThat(line.has("netPrice")).isTrue();
        assertThat(line.has("lineNet")).isTrue();
        assertThat(line.has("unitCost")).isTrue();
        assertThat(line.has("marginPct")).isTrue();
        assertThat(read(SO + "/" + order, SUPERVISOR).has("totalNet")).isTrue();
    }
}
