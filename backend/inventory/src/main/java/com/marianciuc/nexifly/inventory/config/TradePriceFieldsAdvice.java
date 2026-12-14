package com.marianciuc.nexifly.inventory.config;

import java.util.ArrayList;

import com.marianciuc.nexifly.inventory.common.TradePriceVisibility;
import org.springframework.core.MethodParameter;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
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
 * Cuts trade prices ({@link TradePriceVisibility#TRADE_PRICE_KEYS}) at any depth from JSON responses for a warehouse
 * operator who has no price role (WS-2 ruling 3). Runs after {@link CostFieldsAdvice}; knows nothing of the trade
 * packages.
 */
@RestControllerAdvice(basePackages = "com.marianciuc.nexifly.inventory")
@Order(Ordered.LOWEST_PRECEDENCE)
public class TradePriceFieldsAdvice implements ResponseBodyAdvice<Object> {

    /**
     * Deny-list of marketplace packages: trade endpoints must not live in them, they would not be guarded.
     * Marketplace controllers keep their own price fields (offers show {@code netPrice} to the operator today).
     */
    private static final String[] MARKETPLACE_PACKAGES = {
            "com.marianciuc.nexifly.inventory.catalog.", "com.marianciuc.nexifly.inventory.pricing.",
            "com.marianciuc.nexifly.inventory.moderation."};

    private final JsonMapper mapper;

    public TradePriceFieldsAdvice(JsonMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        if (returnType == null) {
            return true;
        }
        String controller = returnType.getContainingClass().getName();
        for (String prefix : MARKETPLACE_PACKAGES) {
            if (controller.startsWith(prefix)) {
                return false;
            }
        }
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType contentType,
                                  Class<? extends HttpMessageConverter<?>> converterType, ServerHttpRequest request,
                                  ServerHttpResponse response) {
        if (body == null || body instanceof ProblemDetail || body instanceof Number || body instanceof CharSequence
                || contentType == null || !contentType.isCompatibleWith(MediaType.APPLICATION_JSON)
                || TradePriceVisibility.canSeeTradePrice()) {
            return body;
        }
        JsonNode tree = body instanceof JsonNode node ? node.deepCopy() : mapper.valueToTree(body);
        strip(tree);
        return tree;
    }

    static void strip(JsonNode node) {
        if (node instanceof ObjectNode obj) {
            for (String key : new ArrayList<>(obj.propertyNames())) {
                if (TradePriceVisibility.TRADE_PRICE_KEYS.contains(key)) {
                    obj.remove(key);
                } else {
                    strip(obj.get(key));
                }
            }
        } else if (node != null && node.isArray()) {
            for (JsonNode child : node) {
                strip(child);
            }
        }
    }
}
