package com.example.beacraft.utils;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The same vectors the brain's blueprint.py is tested against, copied from projectBEA. */
class BlueprintTest {

    @TestFactory
    Stream<DynamicTest> sharedVectors() throws IOException, URISyntaxException {
        Path dir = Path.of(BlueprintTest.class.getResource("/blueprints").toURI());
        List<Path> files;
        try (Stream<Path> s = Files.list(dir)) {
            files = s.filter(p -> p.toString().endsWith(".json")).sorted().toList();
        }
        assertFalse(files.isEmpty(), "the copied vectors are there");
        return files.stream().map(path -> DynamicTest.dynamicTest(path.getFileName().toString(), () -> {
            JsonObject vector = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            JsonObject args = vector.getAsJsonObject("args");
            if (vector.has("error")) {
                var e = assertThrows(Blueprint.BlueprintException.class, () -> Blueprint.expand(args));
                assertTrue(e.getMessage().contains(vector.get("error").getAsString()), e.getMessage());
                return;
            }
            Blueprint.Result bp = Blueprint.expand(args);
            Map<String, String> cells = new HashMap<>();
            bp.cells().forEach((p, b) -> cells.put(p.getX() + "," + p.getY() + "," + p.getZ(), b));
            Map<String, String> want = new HashMap<>();
            for (Map.Entry<String, JsonElement> e : vector.getAsJsonObject("cells").entrySet()) {
                want.put(e.getKey(), e.getValue().getAsString());
            }
            assertEquals(want, cells);
            Map<String, Integer> items = new HashMap<>();
            for (Map.Entry<String, JsonElement> e : vector.getAsJsonObject("items").entrySet()) {
                items.put(e.getKey(), e.getValue().getAsInt());
            }
            assertEquals(items, new HashMap<>(bp.items()));
        }));
    }

    private static JsonObject args(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    @Test
    @DisplayName("rotation is clockwise seen from above: east turns south")
    void rotation() {
        assertEquals(new BlockPos(0, 0, 1), Blueprint.rotate(new BlockPos(1, 0, 0), 90));
        assertEquals(new BlockPos(-1, 0, 0), Blueprint.rotate(new BlockPos(0, 0, 1), 90));
        assertEquals(new BlockPos(-2, 5, -3), Blueprint.rotate(new BlockPos(2, 5, 3), 180));
        assertEquals(new BlockPos(0, 0, -1), Blueprint.rotate(new BlockPos(1, 0, 0), 270));
    }

    @Test
    @DisplayName("block states turn with the build")
    void statesTurn() {
        Blueprint.Result bp = Blueprint.expand(args("""
                {"origin": {"x": 0, "y": 0, "z": 0}, "rotation": 90,
                 "palette": {"D": "oak_door[facing=south]", "L": "oak_log[axis=x]"}, "layers": [["DL"]]}"""));
        assertEquals(Map.of(new BlockPos(0, 0, 0), "oak_door[facing=west]", new BlockPos(0, 0, 1), "oak_log[axis=z]"),
                bp.cells());
        assertEquals(Map.of("oak_door", 1, "oak_log", 1), bp.items());
        assertTrue(Blueprint.satisfied("oak_door[facing=west]", "oak_door"));
    }

    @Test
    @DisplayName("an unknown argument and a bad state are named")
    void errorsAreNamed() {
        var unknown = assertThrows(Blueprint.BlueprintException.class,
                () -> Blueprint.expand(args("{\"origin\": {\"x\": 0, \"y\": 0, \"z\": 0}, \"size\": 3, \"ops\": []}")));
        assertEquals("unknown argument: size", unknown.getMessage());
        var bad = assertThrows(Blueprint.BlueprintException.class, () -> Blueprint.expand(args(
                "{\"origin\": {\"x\": 0, \"y\": 0, \"z\": 0}, \"palette\": {\"D\": \"oak_door[facing]\"}, \"layers\": [[\"D\"]]}")));
        assertTrue(bad.getMessage().startsWith("bad block state"), bad.getMessage());
        var op = assertThrows(Blueprint.BlueprintException.class, () -> Blueprint.expand(args(
                "{\"origin\": {\"x\": 0, \"y\": 0, \"z\": 0}, \"ops\": [{\"op\": \"cube\", \"block\": \"stone\"}]}")));
        assertEquals("ops[0]: op must be one of ['fill', 'roof', 'set', 'walls']", op.getMessage());
    }

    @Test
    @DisplayName("what is already there counts, generic words take any wood")
    void satisfaction() {
        assertTrue(Blueprint.satisfied("dirt", "grass_block"));
        assertTrue(Blueprint.satisfied("torch", "minecraft:wall_torch"));
        assertTrue(Blueprint.satisfied("planks", "cherry_planks"));
        assertFalse(Blueprint.satisfied("cobblestone", "stone"));
        assertTrue(Blueprint.satisfied("air", "cave_air"));
        assertTrue(Blueprint.itemMatches("planks", "dark_oak_planks"));
        assertFalse(Blueprint.itemMatches("planks", "crimson_planks"));
        assertTrue(Blueprint.itemMatches("bed", "red_bed"));
        assertFalse(Blueprint.itemMatches("oak_planks", "birch_planks"));
    }

    @Test
    @DisplayName("the lowest level first, then what is held up, nearest to the last cell placed")
    void nextCell() {
        Set<BlockPos> todo = new java.util.HashSet<>(List.of(new BlockPos(0, 1, 0), new BlockPos(5, 0, 0),
                new BlockPos(1, 0, 0), new BlockPos(9, 0, 0)));
        Set<BlockPos> held = Set.of(new BlockPos(5, 0, 0), new BlockPos(9, 0, 0), new BlockPos(0, 1, 0));
        Blueprint.Next next = Blueprint.next(todo, held::contains, new BlockPos(10, 0, 0));
        assertEquals(new BlockPos(9, 0, 0), next.cell(), "nearest held-up cell of the lowest level");
        todo.remove(next.cell());
        assertEquals(new BlockPos(5, 0, 0), Blueprint.next(todo, held::contains, next.cell()).cell());
        assertEquals(null, Blueprint.next(Set.of(), held::contains, BlockPos.ZERO));
    }

    @Test
    @DisplayName("equal distance goes to the lower position, as the placer always did")
    void nextTies() {
        List<BlockPos> todo = List.of(new BlockPos(1, 0, 0), new BlockPos(-1, 0, 0));
        BlockPos want = new BlockPos(1, 0, 0).asLong() < new BlockPos(-1, 0, 0).asLong() ? new BlockPos(1, 0, 0)
                : new BlockPos(-1, 0, 0);
        assertEquals(want, Blueprint.next(todo, c -> true, BlockPos.ZERO).cell());
    }

    @Test
    @DisplayName("a level with nothing to rest on is handed back whole, never placed")
    void stranded() {
        List<BlockPos> todo = List.of(new BlockPos(0, 10, 0), new BlockPos(1, 10, 0), new BlockPos(0, 11, 0));
        Blueprint.Next next = Blueprint.next(todo, c -> false, BlockPos.ZERO);
        assertEquals(null, next.cell());
        assertEquals(Set.of(new BlockPos(0, 10, 0), new BlockPos(1, 10, 0)), Set.copyOf(next.stranded()));
    }

    @Test
    @DisplayName("the vectors here are the brain's, byte for byte, when both repositories sit side by side")
    void vectorsMatchTheBrain() throws IOException, URISyntaxException {
        Path root = Path.of(System.getProperty("beacraft.root", "."));
        Path brain = root.resolve(Path.of("..", "projectBEA", "tests", "fixtures", "minecraft_blueprints")).normalize();
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.isDirectory(brain), "no projectBEA checkout next to this one");
        Path here = Path.of(BlueprintTest.class.getResource("/blueprints").toURI());
        Map<String, String> mine = new java.util.TreeMap<>();
        Map<String, String> theirs = new java.util.TreeMap<>();
        try (Stream<Path> s = Files.list(here)) {
            for (Path p : s.filter(f -> f.toString().endsWith(".json")).toList()) {
                mine.put(p.getFileName().toString(), Files.readString(p));
            }
        }
        try (Stream<Path> s = Files.list(brain)) {
            for (Path p : s.filter(f -> f.toString().endsWith(".json")).toList()) {
                theirs.put(p.getFileName().toString(), Files.readString(p));
            }
        }
        assertEquals(theirs.keySet(), mine.keySet(), "copy tests/fixtures/minecraft_blueprints/ again");
        for (String name : theirs.keySet()) {
            assertEquals(theirs.get(name), mine.get(name), name + " differs from the brain's copy");
        }
    }

    @Test
    @DisplayName("the shortfall counts any wood for generic planks")
    void shortfall() {
        assertEquals(Map.of("planks", 3, "cobblestone", 4), Blueprint.shortfall(
                Map.of("planks", 10, "cobblestone", 4), Map.of("birch_planks", 6, "oak_planks", 1)));
    }

    @Test
    @DisplayName("a door and a bed cost one item each")
    void pairs() {
        Map<BlockPos, String> cells = new LinkedHashMap<>();
        cells.put(new BlockPos(0, 0, 0), "oak_door");
        cells.put(new BlockPos(0, 1, 0), "oak_door");
        cells.put(new BlockPos(2, 0, 0), "red_bed");
        cells.put(new BlockPos(2, 0, 1), "red_bed");
        assertEquals(Map.of("oak_door", 1, "red_bed", 1), Blueprint.itemsNeeded(cells));
    }

    @Test
    @DisplayName("block names parse the way the brain splits them")
    void specs() {
        BlockSpec s = BlockSpec.parse("minecraft:oak_stairs[facing=east, half=top]");
        assertEquals("oak_stairs", s.name());
        assertEquals(Map.of("facing", "east", "half", "top"), s.props());
        assertEquals("oak_stairs[facing=east,half=top]", s.toString());
        assertEquals("stone", BlockSpec.parse("stone").toString());
        assertThrows(IllegalArgumentException.class, () -> BlockSpec.parse("oak_door[facing=south"));
    }
}
