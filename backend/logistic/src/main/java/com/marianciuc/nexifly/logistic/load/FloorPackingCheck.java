package com.marianciuc.nexifly.logistic.load;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Floor layout check after the VRP (vault 21 §4.5): greedy stacking of stackable pallets of one kind, then 2D shelf
 * First-Fit Decreasing along the body (pallet across: 800 mm → 3 per row, else 1200 mm → 2 per row).
 */
public final class FloorPackingCheck {

    private FloorPackingCheck() {
    }

    public record Result(boolean ok, double usedLengthMm, double ldm) {
    }

    public static Result check(List<HuSpec> units, int bodyLengthMm, int bodyWidthMm, int bodyHeightMm,
                               double payloadKg) {
        double weight = units.stream().mapToDouble(HuSpec::weightKg).sum();
        List<int[]> stacks = stack(units, bodyHeightMm);
        // stacks: {length, width, height}; sort by footprint length desc.
        stacks.sort(Comparator.comparingInt((int[] s) -> Math.max(s[0], s[1])).reversed());
        List<int[]> rows = new ArrayList<>(); // {depth, usedWidth}
        double footprint = 0;
        int maxHeight = 0;
        for (int[] s : stacks) {
            int longSide = Math.max(s[0], s[1]);
            int shortSide = Math.min(s[0], s[1]);
            footprint += longSide / 1000.0 * shortSide / 1000.0;
            maxHeight = Math.max(maxHeight, s[2]);
            boolean placed = false;
            for (int[] row : rows) {
                // Orientation with the short side across first (3 EUR per row), then the long side across.
                if (row[0] >= longSide && row[1] + shortSide <= bodyWidthMm) {
                    row[1] += shortSide;
                    placed = true;
                    break;
                }
                if (row[0] >= shortSide && row[1] + longSide <= bodyWidthMm) {
                    row[1] += longSide;
                    placed = true;
                    break;
                }
            }
            if (!placed) {
                if (shortSide <= bodyWidthMm) {
                    rows.add(new int[]{longSide, shortSide});
                } else {
                    rows.add(new int[]{shortSide, longSide});
                }
            }
        }
        double used = rows.stream().mapToInt(r -> r[0]).sum();
        boolean ok = used <= bodyLengthMm && maxHeight <= bodyHeightMm && weight <= payloadKg;
        return new Result(ok, used, Math.round(footprint / 2.4 * 100) / 100.0);
    }

    /** Pairs stackable pallets of the same kind while the stack fits (height ≤ H − 50 mm, ≤ maxStack). */
    private static List<int[]> stack(List<HuSpec> units, int bodyHeightMm) {
        List<int[]> stacks = new ArrayList<>();
        List<HuSpec> pending = new ArrayList<>(units);
        pending.sort(Comparator.comparingInt(HuSpec::heightMm));
        boolean[] used = new boolean[pending.size()];
        for (int i = 0; i < pending.size(); i++) {
            if (used[i]) {
                continue;
            }
            HuSpec base = pending.get(i);
            used[i] = true;
            int height = base.heightMm();
            int layers = 1;
            if (base.stackable()) {
                for (int j = i + 1; j < pending.size() && layers < base.maxStack(); j++) {
                    HuSpec top = pending.get(j);
                    if (!used[j] && top.stackable() && top.kind() == base.kind()
                            && height + top.heightMm() <= bodyHeightMm - 50) {
                        used[j] = true;
                        height += top.heightMm();
                        layers++;
                    }
                }
            }
            stacks.add(new int[]{base.lengthMm(), base.widthMm(), height});
        }
        return stacks;
    }
}
