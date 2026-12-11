package com.example.beacraft.utils;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * What a name the agent typed means among the things that move or lie about:
 * creatures, players and items on the ground.
 *
 * <p>scan used to look at blocks only, so "sheep" or "bone" always came back as
 * "there is none" with a flock in sight. The names are matched the way blocks
 * are: an exact type when there is one (a plural too), part of a name when
 * there is not, and a handful of words for whole groups.
 */
public final class ThingQuery {

    /** A word that means a whole group of things rather than one kind. */
    public enum Group { NONE, ANIMALS, MONSTERS, PLAYERS, CREATURES, ITEMS }

    private static final Map<String, Group> GROUPS = Map.ofEntries(
            Map.entry("animal", Group.ANIMALS), Map.entry("animals", Group.ANIMALS),
            Map.entry("livestock", Group.ANIMALS),
            Map.entry("mob", Group.MONSTERS), Map.entry("mobs", Group.MONSTERS),
            Map.entry("monster", Group.MONSTERS), Map.entry("monsters", Group.MONSTERS),
            Map.entry("hostile", Group.MONSTERS), Map.entry("hostiles", Group.MONSTERS),
            Map.entry("enemy", Group.MONSTERS), Map.entry("enemies", Group.MONSTERS),
            Map.entry("player", Group.PLAYERS), Map.entry("players", Group.PLAYERS),
            Map.entry("people", Group.PLAYERS), Map.entry("person", Group.PLAYERS),
            Map.entry("creature", Group.CREATURES), Map.entry("creatures", Group.CREATURES),
            Map.entry("entity", Group.CREATURES), Map.entry("entities", Group.CREATURES),
            Map.entry("item", Group.ITEMS), Map.entry("items", Group.ITEMS),
            Map.entry("drop", Group.ITEMS), Map.entry("drops", Group.ITEMS),
            Map.entry("loot", Group.ITEMS));

    // shorter than this, a piece of a name matches half the registry ("ox" is in fox and box)
    private static final int MIN_PARTIAL = 3;

    private ThingQuery() {
    }

    public static Group group(String query) {
        return GROUPS.getOrDefault(BlockQuery.normalize(query), Group.NONE);
    }

    /** The name as typed and its singular: "wolves" is also "wolf", "bones" also "bone". */
    public static Set<String> forms(String query) {
        String q = BlockQuery.normalize(query);
        Set<String> out = new LinkedHashSet<>();
        if (q.isEmpty()) {
            return out;
        }
        out.add(q);
        if (q.endsWith("ves") && q.length() > 4) {
            out.add(q.substring(0, q.length() - 3) + "f");
        }
        if (q.endsWith("ies") && q.length() > 4) {
            out.add(q.substring(0, q.length() - 3) + "y");
        }
        if (q.endsWith("xes") || q.endsWith("ches") || q.endsWith("shes") || q.endsWith("sses")) {
            out.add(q.substring(0, q.length() - 2));
        }
        if (q.endsWith("s") && !q.endsWith("ss") && q.length() > 2) {
            out.add(q.substring(0, q.length() - 1));
        }
        return out;
    }

    /** Is one of these names, or a plural of one, exactly what was asked? */
    public static boolean namesExactly(Collection<String> paths, String query) {
        Set<String> forms = forms(query);
        for (String path : paths) {
            if (forms.contains(path)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Does a registry name answer the query? {@code exact} says the registry
     * holds the asked name itself, and then only that name (or its plural)
     * counts: "zombie" is not a zombie horse.
     */
    public static boolean matches(String path, String query, boolean exact) {
        Set<String> forms = forms(query);
        if (forms.contains(path)) {
            return true;
        }
        if (exact) {
            return false;
        }
        for (String form : forms) {
            if (form.length() >= MIN_PARTIAL && path.contains(form)) {
                return true;
            }
        }
        return false;
    }

    /** An item on the ground: what the inventory calls it, or the same rule as a creature. */
    public static boolean itemMatches(String path, String query, boolean exact) {
        return ItemQuery.matches(path, query) || matches(path, query, exact);
    }

    /** A creature's own name, a player's or a pet's name tag, said in any case. */
    public static boolean nameMatches(String name, String query) {
        if (name == null || name.isBlank()) {
            return false;
        }
        String q = query.strip();
        return name.strip().equalsIgnoreCase(q) || BlockQuery.normalize(name).equals(BlockQuery.normalize(q));
    }
}
