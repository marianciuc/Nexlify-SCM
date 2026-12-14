package com.marianciuc.nexifly.inventory.config;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Set;

import com.marianciuc.nexifly.inventory.common.CostVisibility;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Cuts 💰 fields from every inventory response when the caller may not see costs (vault note 03 §5.1: "без 💰 эти
 * поля вырезаются из ответа"; access is checked at serialization level, not only per endpoint). The response shape
 * is otherwise unchanged; the removed keys are simply absent.
 */
@RestControllerAdvice(basePackages = "com.marianciuc.nexifly.inventory")
public class CostFieldsAdvice implements ResponseBodyAdvice<Object> {

    /** Cost keys anywhere in a response. */
    static final Set<String> COST_KEYS = Set.of(
            "unitCost", "unitCostEstimate", "unitCostBefore", "unitCostAfter", "unitCostNet", "pendingCostDelta",
            "costCorrections", "marginPct", "stockValue", "costs", "cogs", "cogsNet", "minPrice", "exampleCost",
            "landedCost", "belowCost", "lowMargin", "avgUnitCost", "totalValue", "enteredPrice", "valueDiff", "allocated",
            "marginNet", "valueNet");
    /** Generic keys that are money only in stock/document payloads ({@code /api/v1/inventory/**}). */
    static final Set<String> STOCK_MONEY_KEYS = Set.of("value", "price");

    private final JsonMapper mapper;

    public CostFieldsAdvice(JsonMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType contentType,
                                  Class<? extends HttpMessageConverter<?>> converterType, ServerHttpRequest request,
                                  ServerHttpResponse response) {
        if (body == null || body instanceof ProblemDetail || body instanceof Number || body instanceof CharSequence
                || contentType == null || !contentType.isCompatibleWith(MediaType.APPLICATION_JSON)
                || CostVisibility.canSeeCost()) {
            return body;
        }
        boolean stockPayload = request.getURI().getPath().startsWith("/api/v1/inventory/");
        JsonNode tree = mapper.valueToTree(body);
        strip(tree, stockPayload);
        return tree;
    }

    static void strip(JsonNode node, boolean stockPayload) {
        if (node instanceof ObjectNode obj) {
            for (String key : new ArrayList<>(obj.propertyNames())) {
                JsonNode child = obj.get(key);
                if (COST_KEYS.contains(key) || stockPayload && STOCK_MONEY_KEYS.contains(key) && isDecimal(child)) {
                    obj.remove(key);
                } else {
                    strip(child, stockPayload);
                }
            }
        } else if (node != null && node.isArray()) {
            for (JsonNode child : node) {
                strip(child, stockPayload);
            }
        }
    }

    private static boolean isDecimal(JsonNode node) {
        if (node == null || node.isNull()) {
            return true;
        }
        if (node.isNumber()) {
            return true;
        }
        if (!node.isString()) {
            return false;
        }
        try {
            new BigDecimal(node.asString());
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
