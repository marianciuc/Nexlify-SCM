package com.marianciuc.nexifly.orders.support;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.orders.sourcing.SourcingCatalog;

/** In-memory inventory sourcing: no options unless a test sets them (then checkout ranks them). */
public class FakeSourcingCatalog implements SourcingCatalog {

    private final Map<UUID, List<Candidate>> options = new LinkedHashMap<>();
    private List<Line> lastLines = List.of();

    public void set(UUID seller, List<Candidate> candidates) {
        options.put(seller, candidates);
    }

    public void clear() {
        options.clear();
        lastLines = List.of();
    }

    public List<Line> lastLines() {
        return lastLines;
    }

    @Override
    public Map<UUID, List<Candidate>> options(List<Line> lines, Double lat, Double lon) {
        lastLines = List.copyOf(lines);
        return new LinkedHashMap<>(options);
    }
}
