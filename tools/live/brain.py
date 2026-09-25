"""Scenarios seen through projectBEA's own MinecraftClient: what the body model reads.

Runs inside a projectBEA checkout so its client is the one under test:

    make live-brain BEA=../projectBEA
    # = cd ../projectBEA && uv run python <beacraft>/tools/live/brain.py
"""

from __future__ import annotations

import argparse
import asyncio
import inspect
import os
import sys
import tempfile
import time
from pathlib import Path

sys.path.insert(0, os.getcwd())

from rcon import Rcon
from world import FEET, World

try:
    from src.core.skills.minecraft.blueprint import expand, from_template, split_state
    from src.core.skills.minecraft.building import load_templates, with_door_facing
    from src.core.skills.minecraft.buildscript import preview
    from src.core.skills.minecraft.client import MinecraftClient
    from src.core.skills.minecraft.notebook import Notebook
    from src.core.skills.minecraft.places import Places
    from src.core.skills.minecraft.state import count_items
    from src.core.skills.minecraft.tools import build_minecraft_tools
except ImportError:
    sys.exit("run this from a projectBEA checkout: make live-brain BEA=../projectBEA")


async def r_a(c: MinecraftClient, w: World) -> tuple[str, bool]:
    """Auto-eat is running when the body sends move_to, then mine_block."""
    w.set_block((6, FEET, 3), "stone")
    w.give("wooden_pickaxe")
    w.give("bread", 5)
    w.cmd(f"effect give {w.player} hunger 60 99 true")
    await asyncio.sleep(9.0)
    w.cmd(f"effect clear {w.player} hunger")
    t0 = time.time()
    walked = await c.execute("move_to", {"x": 10, "y": FEET, "z": 0})
    t1 = time.time()
    mined = await c.execute("mine_block", {"x": 6, "y": FEET, "z": 3})
    t2 = time.time()
    gone = w.is_block((6, FEET, 3), "air")
    said = f"move_to -> {walked!r} ({t1 - t0:.2f}s); mine_block -> {mined!r} ({t2 - t1:.2f}s); stone gone={gone}"
    return said, walked.startswith("SUCCESS") and mined.startswith("SUCCESS") and gone


async def r_b(c: MinecraftClient, w: World) -> tuple[str, bool]:
    """A zombie hits her during move_to: self-defence must not answer for the walk."""
    w.give("iron_sword")
    w.cmd("kill @e[type=zombie]")
    task = asyncio.create_task(c.execute("move_to", {"x": 18, "y": FEET, "z": 0}))
    await asyncio.sleep(0.4)
    # a real zombie misses as often as it hits: the damage is dealt in its name instead
    w.cmd(f"summon zombie 2 {FEET} 1 {{NoAI:1b}}")
    w.cmd(f"damage {w.player} 2 minecraft:mob_attack by @e[type=zombie,limit=1,sort=nearest]")
    obs = await task
    await asyncio.sleep(1.2)
    x = float(c.latest_state["player"]["position"]["x"])
    w.cmd("kill @e[type=zombie]")
    arrived = x >= 17
    # a success is only true if she is there; an interruption must say so
    honest = obs.startswith("SUCCESS") == arrived
    return f"move_to -> {obs!r} at x={x:.1f}", honest


def _right(w: World, cell: tuple[int, int, int], block: str) -> bool:
    """The cell holds what the build asked for, by the build's own rule for 'good enough'."""
    name = split_state(block)[0]
    if name == "torch":
        return w.is_block(cell, "torch") or w.is_block(cell, "wall_torch")
    return w.is_block(cell, name)


def _score(w: World, cells: dict) -> tuple[int, list[str]]:
    wrong = [f"{c} {b}" for c, b in sorted(cells.items()) if not _right(w, c, b)]
    return len(cells) - len(wrong), wrong


HOUSE_KIT = {"spruce_planks": 64, "spruce_log": 8, "torch": 4, "white_bed": 1, "spruce_door": 1,
             "chest": 1, "iron_shovel": 1}


async def r_house(c: MinecraftClient, w: World) -> tuple[str, bool]:
    """build_template small_wood_house on flat ground, materials given: at least 95% of cells right."""
    for item, n in HOUSE_KIT.items():
        w.give(item, n)
    await asyncio.sleep(2.5)
    registry = build_minecraft_tools(c, Notebook())
    inventory = count_items(c.latest_state)
    t0 = time.time()
    said = await registry.get("build_template").handler(name="small_wood_house", x=3, y=FEET, z=3)
    seconds = time.time() - t0
    args = from_template(with_door_facing(load_templates()["small_wood_house"]), 3, FEET, 3, 0, inventory)
    cells = expand(args).cells
    right, wrong = _score(w, cells)
    door = w.is_block((5, FEET, 8), "spruce_door[facing=north,half=lower]")
    bed = [f for f in ("north", "south", "east", "west") if w.is_block((5, FEET, 4), f"white_bed[facing={f}]")]
    ok = right >= 0.95 * len(cells) and said.startswith(("SUCCESS", "FAILURE_INCOMPLETE"))
    return (f"{right}/{len(cells)} right in {seconds:.0f}s; door facing north={door}; bed foot facing={bed}; "
            f"wrong={wrong[:6]}; said={said!r}"), ok


TOWER = """
for y in range(6):
    walls(0, y, 0, 4, y, 4, 'cobblestone')
fill(0, 6, 0, 4, 6, 4, 'oak_planks')
set(2, 0, 0, 'air')
set(2, 1, 0, 'air')
"""


async def r_tower(c: MinecraftClient, w: World) -> tuple[str, bool]:
    """The D.7 tower through build_script: preview, then confirm; at least 95% of cells right."""
    w.give("cobblestone", 128)
    w.give("oak_planks", 32)
    await asyncio.sleep(2.5)
    registry = build_minecraft_tools(c, Notebook())
    tool = registry.get("build_script").handler
    shown = await tool(code=TOWER, x=-8, y=FEET, z=-8)
    t0 = time.time()
    said = await tool(code=TOWER, x=-8, y=FEET, z=-8, confirm=True)
    seconds = time.time() - t0
    args, _bp, _text = preview(TOWER, -8, FEET, -8, 0, {})
    cells = expand(args).cells
    right, wrong = _score(w, cells)
    ok = shown.startswith("PREVIEW") and right >= 0.95 * len(cells)
    return f"{right}/{len(cells)} right in {seconds:.0f}s; wrong={wrong[:6]}; said={said!r}", ok


async def _call(registry, tool: str, **args):
    out = registry.get(tool).handler(**args)
    return await out if inspect.isawaitable(out) else out


async def r_craft(c: MinecraftClient, w: World) -> tuple[str, bool]:
    """Logs to a wooden pickaxe through the body's own tools: the plan, a failure that carries it, the chain."""
    w.give("oak_log", 1)
    await asyncio.sleep(2.5)
    registry = build_minecraft_tools(c, Notebook())
    plan = await _call(registry, "crafting_plan", item="wooden_pickaxe")
    failed = await _call(registry, "craft_item", item="wooden_pickaxe", count=1)
    w.give("oak_log", 2)
    await asyncio.sleep(2.5)
    said = []
    for item, n in (("oak_planks", 12), ("crafting_table", 1), ("stick", 4), ("wooden_pickaxe", 1)):
        said.append(str(await _call(registry, "craft_item", item=item, count=n)))
        await asyncio.sleep(1.2)
    got, table = w.count("wooden_pickaxe"), w.count("crafting_table")
    ok = (plan.startswith("missing: 1 oak_log") and failed.startswith("FAILURE_")
          and "\ncrafting_plan:\n" in failed and all(x.startswith("SUCCESS") for x in said)
          and got == 1 and table == 1)
    return (f"plan={plan.splitlines()[0]!r}; failed={failed.splitlines()[0]!r} (+plan: "
            f"{'crafting_plan:' in failed}); chain={[x.split(':')[0] for x in said]}; "
            f"last={said[-1]!r}; pickaxe={got} table={table}"), ok


async def r_places(c: MinecraftClient, w: World) -> tuple[str, bool]:
    """remember_place where she stands, walk off, go_to_place back: she ends where she was."""
    await asyncio.sleep(2.5)
    with tempfile.TemporaryDirectory() as tmp:
        book = Places(Path(tmp) / "places.json")
        registry = build_minecraft_tools(c, Notebook(), places=book)
        kept = await _call(registry, "remember_place", name="Spawn Spot")
        away = await _call(registry, "move_to", x=12, y=FEET, z=6)
        back = await _call(registry, "go_to_place", name="spawn spot")
        saved = (Path(tmp) / "places.json").exists()
    x, _, z = w.pos()
    d = ((x - 0.5) ** 2 + (z - 0.5) ** 2) ** 0.5
    ok = kept.startswith("remembered spawn_spot at (0, -57, 0)") and away.startswith("SUCCESS") \
        and back.startswith("SUCCESS") and d <= 1.6 and saved
    return f"kept={kept!r}; back={back!r}; now {d:.1f} from it; file={saved}", ok


SCENARIOS = {"R-A": r_a, "R-B": r_b, "R-house": r_house, "R-tower": r_tower, "R-craft": r_craft, "R-places": r_places}


async def main() -> None:
    w = World(Rcon())
    c = MinecraftClient("ws://127.0.0.1:8080", asyncio.get_running_loop())
    c.connect()
    await asyncio.wait_for(c.wait_until_ready(), 20)
    ap = argparse.ArgumentParser()
    ap.add_argument("--only", default="", help="comma-separated ids, e.g. R-house,R-tower")
    only = [x for x in ap.parse_args().only.split(",") if x]
    ok_all = True
    for name, fn in SCENARIOS.items():
        if only and name not in only:
            continue
        w.reset()
        await asyncio.sleep(1.5)
        said, ok = await fn(c, w)
        ok_all &= ok
        print(f"{name:5} {'PASS' if ok else 'FAIL'}  {said}", flush=True)
        try:
            # a protocol-1 jar never answers stop_moving when nothing is running
            await asyncio.wait_for(c.execute("stop_moving", {}), 3.0)
        except asyncio.TimeoutError:
            pass
        await asyncio.sleep(1.0)
    c.stop()
    sys.exit(0 if ok_all else 1)


if __name__ == "__main__":
    asyncio.run(main())
