package com.marianciuc.nexifly.inventory.catalog;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.inventory.common.JsonText;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;
import tools.jackson.core.type.TypeReference;

@Entity
@Table(name = "master_products")
@Getter
@Setter
public class MasterProduct {

    public record Param(String label, String value) {
    }

    private static final TypeReference<List<Param>> PARAMS = new TypeReference<>() {
    };
    private static final TypeReference<LinkedHashMap<String, String>> ATTRS = new TypeReference<>() {
    };

    @Id
    private UUID id;
    private String name;
    @Column(name = "name_normalized")
    private String nameNormalized;
    private String gtin;
    private String brand = "";
    @Column(name = "category_id")
    private String categoryId;
    @Enumerated(EnumType.STRING)
    private MasterProductStatus status;
    @Column(name = "merged_into_id")
    private UUID mergedIntoId;
    @Column(name = "phasing_out")
    private boolean phasingOut;
    @Column(name = "provisional_until")
    private Instant provisionalUntil;
    private String unit = "szt.";
    @Column(name = "params")
    private String paramsJson = "[]";
    @Column(name = "attributes")
    private String attributesJson = "{}";
    @Column(name = "volume_l")
    private BigDecimal volumeL;
    private String application;
    private int photos;
    private String pallet = "";
    @Column(name = "weight_kg")
    private BigDecimal weightKg = BigDecimal.ZERO;
    private boolean verified;
    private int watchers;
    @Column(name = "created_by_company")
    private UUID createdByCompany;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "updated_at")
    private Instant updatedAt;
    @Version
    private long version;

    public List<Param> params() {
        return JsonText.read(paramsJson, PARAMS, List.of());
    }

    public void params(List<Param> params) {
        this.paramsJson = JsonText.write(params == null ? List.of() : params);
    }

    public Map<String, String> attributes() {
        return JsonText.read(attributesJson, ATTRS, new LinkedHashMap<>());
    }

    public void attributes(Map<String, String> attributes) {
        this.attributesJson = JsonText.write(attributes == null ? Map.of() : attributes);
    }

    public void rename(String newName) {
        this.name = newName;
        this.nameNormalized = normalize(newName);
    }

    public static String normalize(String name) {
        if (name == null) {
            return "";
        }
        String n = java.text.Normalizer.normalize(name.toLowerCase(Locale.ROOT), java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replace('ł', 'l')
                .replaceAll("[^a-z0-9]+", " ")
                .trim();
        return n.length() > 255 ? n.substring(0, 255) : n;
    }
}
