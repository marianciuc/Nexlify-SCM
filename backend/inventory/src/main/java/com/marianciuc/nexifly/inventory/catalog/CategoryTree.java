package com.marianciuc.nexifly.inventory.catalog;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Category lookups (the tree is small: loaded per call). */
@Component
@Transactional(readOnly = true)
public class CategoryTree {

    public static final String SEPARATOR = " › ";

    private final CategoryRepository categories;

    public CategoryTree(CategoryRepository categories) {
        this.categories = categories;
    }

    public Map<String, Category> all() {
        return categories.findAll().stream().collect(Collectors.toMap(Category::getId, Function.identity()));
    }

    /** Names from the top-level category down to {@code categoryId}. */
    public List<String> path(String categoryId) {
        return path(all(), categoryId);
    }

    public static List<String> path(Map<String, Category> all, String categoryId) {
        List<String> names = new ArrayList<>();
        Category c = all.get(categoryId);
        int guard = 0;
        while (c != null && guard++ < 16) {
            names.add(c.getName());
            c = c.getParentId() == null ? null : all.get(c.getParentId());
        }
        Collections.reverse(names);
        return names;
    }

    public static List<String> pathIds(Map<String, Category> all, String categoryId) {
        List<String> ids = new ArrayList<>();
        Category c = all.get(categoryId);
        int guard = 0;
        while (c != null && guard++ < 16) {
            ids.add(c.getId());
            c = c.getParentId() == null ? null : all.get(c.getParentId());
        }
        Collections.reverse(ids);
        return ids;
    }

    public static String topId(Map<String, Category> all, String categoryId) {
        List<String> ids = pathIds(all, categoryId);
        return ids.isEmpty() ? categoryId : ids.getFirst();
    }

    /** "Chemia profesjonalna › Środki czyszczące". */
    public static String label(Map<String, Category> all, String categoryId) {
        return String.join(SEPARATOR, path(all, categoryId));
    }

    /** Leaf categories (no children). */
    public static List<Category> leaves(Map<String, Category> all) {
        var parents = all.values().stream().map(Category::getParentId).filter(java.util.Objects::nonNull)
                .collect(Collectors.toSet());
        return all.values().stream().filter(c -> !parents.contains(c.getId()))
                .sorted(java.util.Comparator.comparing(c -> label(all, c.getId())))
                .toList();
    }

    /**
     * Resolves a category from a free-form value: id, leaf name or a label ("Chemia › Środki czyszczące").
     * Returns null when nothing matches.
     */
    public static Category resolve(Map<String, Category> all, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        if (all.containsKey(value)) {
            return all.get(value);
        }
        String v = value.trim();
        for (Category c : all.values()) {
            if (label(all, c.getId()).equalsIgnoreCase(v)) {
                return c;
            }
        }
        String last = v.contains("›") ? v.substring(v.lastIndexOf('›') + 1).trim() : v;
        return all.values().stream().filter(c -> c.getName().equalsIgnoreCase(last)).findFirst().orElse(null);
    }
}
