package com.example.beacraft.utils;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A block as the agent names it: {@code oak_door[facing=south,half=lower]}.
 *
 * <p>The syntax is vanilla's own, so whatever the agent learnt from commands
 * works here. Parsing follows the brain's {@code split_state} to the letter:
 * the same string must mean the same block on both sides of the socket.
 */
public record BlockSpec(String name, Map<String, String> props) {

    public BlockSpec {
        props = Collections.unmodifiableMap(new LinkedHashMap<>(props));
    }

    public static BlockSpec parse(String raw) {
        String block = raw.startsWith("minecraft:") ? raw.substring("minecraft:".length()) : raw;
        int open = block.indexOf('[');
        if (open < 0) {
            return new BlockSpec(block, Map.of());
        }
        String rest = block.substring(open + 1);
        if (!rest.endsWith("]")) {
            throw new IllegalArgumentException("bad block state: " + raw);
        }
        Map<String, String> props = new LinkedHashMap<>();
        for (String pair : rest.substring(0, rest.length() - 1).split(",")) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            if (eq < 0) {
                throw new IllegalArgumentException("bad block state: " + raw);
            }
            props.put(pair.substring(0, eq).strip(), pair.substring(eq + 1).strip());
        }
        return new BlockSpec(block.substring(0, open), props);
    }

    @Override
    public String toString() {
        if (props.isEmpty()) {
            return name;
        }
        StringBuilder out = new StringBuilder(name).append('[');
        boolean first = true;
        for (Map.Entry<String, String> e : props.entrySet()) {
            if (!first) {
                out.append(',');
            }
            out.append(e.getKey()).append('=').append(e.getValue());
            first = false;
        }
        return out.append(']').toString();
    }
}
