package com.marianciuc.nexifly.inventory.common;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Splits id lists for {@code IN (:ids)} queries, which the JDBC driver limits to 32 767 bind parameters. */
public final class Chunks {

    /** Well below the driver's parameter limit. */
    public static final int IN_LIMIT = 1000;

    private Chunks() {
    }

    public static <T> List<List<T>> of(Collection<T> items, int size) {
        List<T> all = new ArrayList<>(items);
        List<List<T>> out = new ArrayList<>();
        for (int i = 0; i < all.size(); i += size) {
            out.add(all.subList(i, Math.min(all.size(), i + size)));
        }
        return out;
    }

    public static <T> List<List<T>> of(Collection<T> items) {
        return of(items, IN_LIMIT);
    }
}
