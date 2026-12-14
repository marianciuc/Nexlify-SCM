package com.marianciuc.nexifly.logistic.shipment;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.domain.ProductLoadProfileEn;
import com.marianciuc.nexifly.logistic.domain.repo.ProductLoadProfileRepository;
import com.marianciuc.nexifly.logistic.load.LoadLine;
import com.marianciuc.nexifly.logistic.load.PackagingLevel;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;

/** Order lines (JSON) → {@link LoadLine}s with the projected packaging profiles. */
@Component
public class LoadProfiles {

    private static final TypeReference<List<PackagingLevel>> LEVELS = new TypeReference<>() {
    };

    private final ProductLoadProfileRepository profiles;
    private final Json json;

    public LoadProfiles(ProductLoadProfileRepository profiles, Json json) {
        this.profiles = profiles;
        this.json = json;
    }

    public List<LoadLine> lines(JsonNode lines) {
        List<LoadLine> result = new ArrayList<>();
        if (lines == null || !lines.isArray()) {
            return result;
        }
        for (JsonNode line : lines) {
            String productId = text(line, "productId");
            String key = productId != null ? productId : text(line, "offerId");
            int qty = (int) Math.ceil(line.path("qty").asDouble(0));
            result.add(new LoadLine(key, qty, packaging(productId)));
        }
        return result;
    }

    public List<PackagingLevel> packaging(String productId) {
        if (productId == null) {
            return List.of();
        }
        try {
            return profiles.findById(UUID.fromString(productId))
                    .map(ProductLoadProfileEn::getPackaging)
                    .map(p -> json.read(p, LEVELS))
                    .orElse(List.of());
        } catch (IllegalArgumentException notUuid) {
            return List.of();
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asString();
    }
}
