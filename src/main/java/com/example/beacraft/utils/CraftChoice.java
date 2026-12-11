package com.example.beacraft.utils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The choices behind a craft that need no running game: which recipe to try
 * first, and which of the things she carries goes in each cell.
 *
 * <p>On a modded server the recipe book can hold an odd recipe for a common
 * item (a chest out of a bamboo chest and a lever) while the plain one is never
 * unlocked; and a cell can take several things, one of which another recipe of
 * the same shape also takes, so the grid makes something else. Both are
 * decided here on item ids, "minecraft:cobblestone".
 */
public final class CraftChoice {

    // grids tried for one recipe before giving up on it
    public static final int MAX_PLANS = 16;

    private CraftChoice() {
    }

    /**
     * Lower is tried first. What she can make now comes before what she cannot.
     * Among those she can make, the book's recipe comes first: the server fills
     * the grid itself. Among those she cannot, the hand's comes first, since it
     * is the game's own recipe and the one worth naming as missing. Then the
     * game's own recipes before a mod's, then one that needs no table.
     */
    public static int rank(boolean feasible, boolean fromBook, boolean vanilla, boolean fits2x2) {
        int source = feasible == fromBook ? 0 : 4;
        return (feasible ? 0 : 8) + source + (vanilla ? 0 : 2) + (fits2x2 ? 0 : 1);
    }

    /** What goes in each cell, and how many crafts the grid holds. */
    public record Plan(List<String> cells, int times) {
    }

    /**
     * The ways to fill the grid for {@code times} crafts, best first, at most
     * {@code limit}. {@code cells} holds, for each cell, the items it takes in
     * the recipe's order, or null for an empty cell. Cells that take the same
     * things get the same item. An item she does not want ({@code avoid},
     * because it already made the wrong thing) or that another cell also takes
     * goes last: the fewer ways a grid can be read, the likelier the server
     * reads it as the recipe she meant. When no grid holds {@code times}
     * crafts, the most it can hold is offered instead.
     */
    public static List<Plan> plans(List<List<String>> cells, Map<String, Integer> have, int times,
            Set<String> avoid, int limit) {
        for (int t = Math.max(1, times); t >= 1; t--) {
            List<Plan> out = plansFor(cells, have, t, avoid, limit);
            if (!out.isEmpty()) {
                return out;
            }
        }
        return List.of();
    }

    private static List<Plan> plansFor(List<List<String>> cells, Map<String, Integer> have, int times,
            Set<String> avoid, int limit) {
        // the cells that take the same things, in order of first appearance
        Map<List<String>, List<Integer>> groups = new LinkedHashMap<>();
        for (int i = 0; i < cells.size(); i++) {
            if (cells.get(i) != null) {
                groups.computeIfAbsent(cells.get(i), k -> new ArrayList<>()).add(i);
            }
        }
        List<List<String>> keys = new ArrayList<>(groups.keySet());
        List<List<String>> options = new ArrayList<>();
        for (List<String> key : keys) {
            List<String> held = new ArrayList<>();
            for (String id : key) {
                if (have.getOrDefault(id, 0) > 0 && !held.contains(id)) {
                    held.add(id);
                }
            }
            held.sort((a, b) -> Integer.compare(cost(a, key, keys, avoid), cost(b, key, keys, avoid)));
            if (held.isEmpty()) {
                return List.of();
            }
            options.add(held);
        }
        List<Plan> out = new ArrayList<>();
        List<int[]> picks = new ArrayList<>();
        combine(options, new int[options.size()], 0, picks, limit * 8);
        // cheapest first; the order they were found in breaks ties
        List<int[]> sorted = new ArrayList<>(picks);
        sorted.sort((a, b) -> Integer.compare(total(a, options, keys, avoid), total(b, options, keys, avoid)));
        for (int[] pick : sorted) {
            Map<String, Integer> need = new HashMap<>();
            String[] grid = new String[cells.size()];
            for (int g = 0; g < keys.size(); g++) {
                String id = options.get(g).get(pick[g]);
                for (int cell : groups.get(keys.get(g))) {
                    grid[cell] = id;
                    need.merge(id, times, Integer::sum);
                }
            }
            if (fits(need, have)) {
                out.add(new Plan(java.util.Arrays.asList(grid), times));
                if (out.size() >= limit) {
                    break;
                }
            }
        }
        if (out.isEmpty()) {
            Plan mixed = mixed(cells, have, times, avoid, keys);
            if (mixed != null) {
                out.add(mixed);
            }
        }
        return out;
    }

    // one cell at a time with whatever is left: for when no single item fills a group of cells
    private static Plan mixed(List<List<String>> cells, Map<String, Integer> have, int times, Set<String> avoid,
            List<List<String>> keys) {
        Map<String, Integer> left = new HashMap<>(have);
        String[] grid = new String[cells.size()];
        for (int i = 0; i < cells.size(); i++) {
            List<String> key = cells.get(i);
            if (key == null) {
                continue;
            }
            String best = null;
            for (String id : key) {
                if (left.getOrDefault(id, 0) >= times
                        && (best == null || cost(id, key, keys, avoid) < cost(best, key, keys, avoid))) {
                    best = id;
                }
            }
            if (best == null) {
                return null;
            }
            left.merge(best, -times, Integer::sum);
            grid[i] = best;
        }
        return new Plan(java.util.Arrays.asList(grid), times);
    }

    private static void combine(List<List<String>> options, int[] at, int g, List<int[]> out, int max) {
        if (out.size() >= max) {
            return;
        }
        if (g == options.size()) {
            out.add(at.clone());
            return;
        }
        for (int i = 0; i < options.get(g).size(); i++) {
            at[g] = i;
            combine(options, at, g + 1, out, max);
        }
    }

    private static int total(int[] pick, List<List<String>> options, List<List<String>> keys, Set<String> avoid) {
        int sum = 0;
        for (int g = 0; g < pick.length; g++) {
            sum += cost(options.get(g).get(pick[g]), keys.get(g), keys, avoid);
        }
        return sum;
    }

    // avoided ones last, then what another kind of cell also takes, then a mod's, then the recipe's own order
    static int cost(String id, List<String> key, List<List<String>> keys, Set<String> avoid) {
        int cost = avoid.contains(id) ? 1000 : 0;
        for (List<String> other : keys) {
            if (!other.equals(key) && other.contains(id)) {
                cost += 100;
                break;
            }
        }
        if (!id.startsWith("minecraft:")) {
            cost += 50;
        }
        return cost + Math.min(49, key.indexOf(id));
    }

    private static boolean fits(Map<String, Integer> need, Map<String, Integer> have) {
        for (Map.Entry<String, Integer> e : need.entrySet()) {
            if (have.getOrDefault(e.getKey(), 0) < e.getValue()) {
                return false;
            }
        }
        return true;
    }

    /** The items in a plan that had another choice: the ones to avoid when the grid made the wrong thing. */
    public static Set<String> ambiguous(List<List<String>> cells, Plan plan, Map<String, Integer> have) {
        Set<String> out = new HashSet<>();
        for (int i = 0; i < cells.size(); i++) {
            List<String> key = cells.get(i);
            if (key == null || plan.cells().get(i) == null) {
                continue;
            }
            long held = key.stream().filter(id -> have.getOrDefault(id, 0) > 0).distinct().count();
            if (held > 1) {
                out.add(plan.cells().get(i));
            }
        }
        return out;
    }
}
