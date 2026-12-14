package com.marianciuc.nexifly.inventory.moderation;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.inventory.common.JsonText;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import tools.jackson.core.type.TypeReference;

/** Category attribute schema row (SCR-705; type TEXT | NUMBER | NUMBER_UNIT | LIST | FILE | BOOLEAN). */
@Entity
@Table(name = "category_attributes")
@Getter
@Setter
public class CategoryAttribute {

    private static final TypeReference<List<String>> VALUES = new TypeReference<>() {
    };

    @Id
    private UUID id;
    @Column(name = "category_id")
    private String categoryId;
    private String name;
    private String type;
    private String unit;
    private boolean required;
    private boolean filterable;
    @Column(name = "allowed_values")
    private String valuesJson = "[]";
    @Column(name = "sort_order")
    private int sortOrder;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "updated_at")
    private Instant updatedAt;

    public List<String> values() {
        return JsonText.read(valuesJson, VALUES, List.of());
    }

    public void values(List<String> values) {
        this.valuesJson = JsonText.write(values == null ? List.of() : values);
    }
}
