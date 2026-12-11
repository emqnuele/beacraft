# /// script
# requires-python = ">=3.10"
# dependencies = ["websocket-client>=1.6"]
# ///
"""The live scenarios: what the mod reports next to what the world says.

    uv run tools/live/scenarios.py                     # everything
    uv run tools/live/scenarios.py --only place,mine   # by group or by id (E7, E-match…)
    uv run tools/live/scenarios.py --list

Needs `make live-server` and `make live-client` running. Every scenario resets
the flat world over RCON, sends real actions over the websocket, and then asks
the server - never the mod - what actually happened. A row passes when the mod
did what the action is for and said so truthfully; `expect` says what that is.
"""

from __future__ import annotations

import argparse
import base64
import json
import math
import platform
import subprocess
import sys
import time
from collections.abc import Callable
from dataclasses import asdict, dataclass
from pathlib import Path

from mod import Mod, Packet, text_of
from rcon import Rcon
from world import FEET, GROUND, Cell, World

ROOT = Path(__file__).resolve().parents[2]
DEFAULT_LOG = ROOT / "run-server" / "scenarios.jsonl"


@dataclass
class Row:
    sid: str
    group: str
    what: str
    expect: str
    said: str = ""
    world: str = ""
    ok: bool = False
    seconds: float = 0.0
    # it could not be tried here (the game has the focus): neither a pass nor a fail
    skipped: bool = False


@dataclass
class Scenario:
    sid: str
    group: str
    what: str
    expect: str
    fn: Callable[[Ctx, Row], None]


SCENARIOS: list[Scenario] = []


def scenario(sid: str, group: str, what: str, expect: str):
    def register(fn: Callable[[Ctx, Row], None]):
        SCENARIOS.append(Scenario(sid, group, what, expect, fn))
        return fn
    return register


class Ctx:
    def __init__(self, mod: Mod, world: World, unfocus: bool):
        self.mod = mod
        self.w = world
        self.unfocus = unfocus

    def fresh(self, wait: float = 1.3) -> Packet:
        return self.mod.fresh_state(wait)

    def run(self, action: str, timeout: float = 30.0, **params) -> tuple[Packet | None, float]:
        return self.mod.run(action, timeout=timeout, **params)

    def settle(self) -> None:
        """Nothing left running, and its answer already in, before the next scenario."""
        if self.mod.state.get("is_busy"):
            self.mod.run("stop_moving", timeout=3.0)
        time.sleep(0.8)

    def settled_pos(self, timeout: float = 3.0) -> tuple[float, float, float]:
        # the server trails the client by a tick or two at walk speed; judge where she settled
        x, _, z = self.w.pos()
        deadline = time.time() + timeout
        while time.time() < deadline:
            time.sleep(0.15)
            latest = self.w.pos()
            if (math.floor(latest[0]), math.floor(latest[2])) == (math.floor(x), math.floor(z)):
                return latest
            x, _, z = latest
        return latest


def result_of(p: Packet | None) -> str:
    return str((p or {}).get("result") or "")


def succeeded(p: Packet | None) -> bool:
    return result_of(p) == "SUCCESS"


# --- placing -----------------------------------------------------------------

@scenario("E1", "place", "place_block 10 blocks away",
          "walks into reach and places it, or refuses; never SUCCESS on nothing")
def e1(c: Ctx, row: Row) -> None:
    c.w.give("cobblestone", 64)
    c.fresh()
    p, row.seconds = c.run("place_block", x=10, y=FEET, z=0, block="cobblestone")
    placed = c.w.is_block((10, FEET, 0), "cobblestone")
    row.said, row.world = text_of(p), f"placed={placed}"
    row.ok = placed and succeeded(p)


@scenario("E2", "place", "place_block 2 blocks away on the ground", "SUCCESS and placed")
def e2(c: Ctx, row: Row) -> None:
    c.w.give("cobblestone", 64)
    c.fresh()
    p, row.seconds = c.run("place_block", x=2, y=FEET, z=0, block="cobblestone")
    placed = c.w.is_block((2, FEET, 0), "cobblestone")
    row.said, row.world = text_of(p), f"placed={placed}"
    row.ok = placed and succeeded(p)


@scenario("E3", "place", "place_block on a cell grass already fills",
          "refuses (occupied); nothing lands one block above")
def e3(c: Ctx, row: Row) -> None:
    c.w.give("cobblestone", 64)
    c.fresh()
    p, row.seconds = c.run("place_block", x=0, y=GROUND, z=2, block="cobblestone")
    above = c.w.is_block((0, FEET, 2), "cobblestone")
    grass = c.w.is_block((0, GROUND, 2), "grass_block")
    row.said, row.world = text_of(p), f"grass_kept={grass} block_above={above}"
    row.ok = grass and not above and not succeeded(p)


@scenario("E4", "place", "place_block floating in reach, nothing next to it",
          "refuses (no support); nothing air-placed")
def e4(c: Ctx, row: Row) -> None:
    c.w.give("cobblestone", 64)
    c.fresh()
    p, row.seconds = c.run("place_block", x=2, y=FEET + 3, z=-1, block="cobblestone")
    placed = c.w.is_block((2, FEET + 3, -1), "cobblestone")
    row.said, row.world = text_of(p), f"placed={placed}"
    row.ok = not placed and not succeeded(p)


@scenario("E5", "place", "place_block with the block only in the main inventory",
          "SUCCESS and placed")
def e5(c: Ctx, row: Row) -> None:
    c.w.cmd(f"item replace entity {c.w.player} container.9 with cobblestone 64")
    c.fresh()
    p, row.seconds = c.run("place_block", x=2, y=FEET, z=0, block="cobblestone")
    placed = c.w.is_block((2, FEET, 0), "cobblestone")
    row.said, row.world = text_of(p), f"placed={placed}"
    row.ok = placed and succeeded(p)


WALL_NEAR = [(x, y, 3) for y in range(FEET, FEET + 3) for x in range(-2, 3)]
WALL_FAR = [(x, y, 12) for y in range(FEET, FEET + 3) for x in range(-2, 3)]


def _wall(c: Ctx, row: Row, cells: list[tuple[int, int, int]]) -> None:
    c.w.give("cobblestone", 64)
    c.fresh()
    results = []
    t0 = time.time()
    for x, y, z in cells:
        p, _ = c.run("place_block", timeout=30.0, x=x, y=y, z=z, block="cobblestone")
        results.append(result_of(p) or "none")
    row.seconds = time.time() - t0
    placed = c.w.placed(cells, "cobblestone")
    counts: dict[str, int] = {}
    for r in results:
        counts[r] = counts.get(r, 0) + 1
    row.said = ", ".join(f"{k}×{v}" for k, v in sorted(counts.items()))
    row.world = f"placed {placed}/{len(cells)}"
    row.ok = placed == len(cells) and counts.get("SUCCESS", 0) == len(cells)


@scenario("E18", "place", "5x3 wall 3 blocks away, 15 place_block bottom-up", "15/15, all SUCCESS")
def e18(c: Ctx, row: Row) -> None:
    _wall(c, row, WALL_NEAR)


@scenario("E18b", "place", "the same wall 12 blocks away", "15/15, all SUCCESS (walking)")
def e18b(c: Ctx, row: Row) -> None:
    _wall(c, row, WALL_FAR)


@scenario("E-replace", "place", "place_block with replace on a cell stone fills",
          "breaks the stone, places the block there")
def e_replace(c: Ctx, row: Row) -> None:
    c.w.set_block((2, FEET, 0), "stone")
    c.w.give("cobblestone", 8)
    c.fresh()
    p, row.seconds = c.run("place_block", x=2, y=FEET, z=0, block="cobblestone", replace=True)
    placed = c.w.is_block((2, FEET, 0), "cobblestone")
    row.said, row.world = text_of(p), f"placed={placed}"
    row.ok = placed and succeeded(p)


@scenario("E-body", "place", "place_block on the cell she stands in",
          "steps aside and places it")
def e_body(c: Ctx, row: Row) -> None:
    c.w.give("cobblestone", 8)
    c.fresh()
    p, row.seconds = c.run("place_block", x=0, y=FEET, z=0, block="cobblestone")
    placed = c.w.is_block((0, FEET, 0), "cobblestone")
    row.said, row.world = text_of(p), f"placed={placed}"
    row.ok = placed and succeeded(p)


@scenario("E-table", "place", "place_block whose only support is a crafting table",
          "placed on top of it, and the table screen is not opened")
def e_table(c: Ctx, row: Row) -> None:
    c.w.set_block((2, FEET, 0), "crafting_table")
    c.w.give("cobblestone", 8)
    c.fresh()
    p, row.seconds = c.run("place_block", x=2, y=FEET + 1, z=0, block="cobblestone")
    placed = c.w.is_block((2, FEET + 1, 0), "cobblestone")
    state = c.fresh()
    gui = bool((state.get("gui_state") or {}).get("is_open"))
    row.said, row.world = text_of(p), f"placed={placed} gui={gui}"
    row.ok = placed and succeeded(p) and not gui


# each: (id, item to give, block asked for, cells that set it up)
ORIENTED = [
    ("O-door", "oak_door", "oak_door[facing=south]", []),
    ("O-stairs", "oak_stairs", "oak_stairs[facing=east,half=top]", [((2, FEET + 1, 0), "stone")]),
    ("O-log", "oak_log", "oak_log[axis=x]", [((3, FEET, 0), "stone")]),
    ("O-chest", "chest", "chest[facing=west]", []),
    ("O-furnace", "furnace", "furnace[facing=north]", []),
    ("O-slab", "oak_slab", "oak_slab[type=top]", [((2, FEET + 1, 0), "stone")]),
    ("O-trapdoor", "oak_trapdoor", "oak_trapdoor[facing=north,half=top]", [((2, FEET, 1), "stone")]),
    ("O-bed", "red_bed", "red_bed[facing=east]", []),
    ("O-torch", "torch", "wall_torch[facing=east]", [((1, FEET, 0), "stone")]),
    ("O-gate", "oak_fence_gate", "oak_fence_gate[facing=south]", []),
]


def _oriented(item: str, block: str, setup: list) -> Callable[[Ctx, Row], None]:
    def run(c: Ctx, row: Row) -> None:
        for cell, what in setup:
            c.w.set_block(cell, what)
        c.w.give(item, 2)
        c.fresh()
        p, row.seconds = c.run("place_block", x=2, y=FEET, z=0, block=block)
        exact = c.w.is_block((2, FEET, 0), block)
        row.said, row.world = text_of(p), f"exact={exact}"
        row.ok = exact and succeeded(p)
    return run


for _sid, _item, _block, _setup in ORIENTED:
    scenario(_sid, "orient", f"place_block {_block}", "placed with exactly that state")(
        _oriented(_item, _block, _setup))


# --- building ----------------------------------------------------------------

WALL_OPS = {"origin": {"x": -2, "y": FEET, "z": 12},
            "ops": [{"op": "fill", "from": [0, 0, 0], "to": [4, 2, 0], "block": "cobblestone"}]}


@scenario("B-wall", "build", "build: the 5x3 wall 12 blocks away, as one fill op",
          "SUCCESS, 15/15 cells, walking there on her own")
def b_wall(c: Ctx, row: Row) -> None:
    c.w.give("cobblestone", 64)
    c.fresh()
    p, row.seconds = c.run("build", timeout=620.0, **WALL_OPS)
    placed = c.w.placed(WALL_FAR, "cobblestone")
    row.said, row.world = text_of(p), f"placed {placed}/15"
    row.ok = placed == 15 and succeeded(p)


@scenario("B-dry", "build", "build dry_run with 10 of the 15 cobblestone the wall takes",
          "says 5 are missing, places nothing")
def b_dry(c: Ctx, row: Row) -> None:
    c.w.give("cobblestone", 10)
    c.fresh()
    p, row.seconds = c.run("build", dry_run=True, **WALL_OPS)
    placed = c.w.placed(WALL_FAR, "cobblestone")
    row.said, row.world = text_of(p), f"placed {placed}/15"
    row.ok = placed == 0 and succeeded(p) and "missing: 5 cobblestone" in text_of(p)


@scenario("B-float", "build", "build a row whose only support is a cell the build lacks material for",
          "places what it can and counts every cell it had no block for as missing")
def b_float(c: Ctx, row: Row) -> None:
    c.w.give("cobblestone", 2)
    c.fresh()
    # a post of three, then a beam of three off its top: 6 cobblestone, she has 2
    args = {"origin": {"x": 3, "y": FEET, "z": 0},
            "ops": [{"op": "fill", "from": [0, 0, 0], "to": [0, 2, 0], "block": "cobblestone"},
                    {"op": "fill", "from": [1, 2, 0], "to": [3, 2, 0], "block": "cobblestone"}]}
    p, row.seconds = c.run("build", timeout=620.0, **args)
    placed = c.w.placed([(3, FEET, 0), (3, FEET + 1, 0)], "cobblestone")
    said = text_of(p)
    row.said, row.world = said, f"post {placed}/2"
    row.ok = placed == 2 and result_of(p) == "FAILURE_INCOMPLETE" and "missing 4 cobblestone" in said


@scenario("B-clear", "build", "build a doorway through a stone wall: two air cells",
          "breaks exactly those two, SUCCESS")
def b_clear(c: Ctx, row: Row) -> None:
    c.w.fill((-1, FEET, 3), (1, FEET + 2, 3), "stone")
    c.w.give("stone_pickaxe")
    c.fresh()
    args = {"origin": {"x": 0, "y": FEET, "z": 3}, "palette": {".": "air"}, "layers": [["."], ["."]]}
    p, row.seconds = c.run("build", timeout=620.0, **args)
    open_ = c.w.placed([(0, FEET, 3), (0, FEET + 1, 3)], "air")
    kept = c.w.placed([(-1, FEET, 3), (1, FEET, 3), (0, FEET + 2, 3)], "stone")
    row.said, row.world = text_of(p), f"opened {open_}/2 kept {kept}/3"
    row.ok = open_ == 2 and kept == 3 and succeeded(p)


# --- mining ------------------------------------------------------------------

@scenario("E7", "mine", "mine_block stone 4 blocks away",
          "SUCCESS, the drop is in the inventory, nothing left on the ground")
def e7(c: Ctx, row: Row) -> None:
    c.w.set_block((4, FEET, 0), "stone")
    c.w.give("wooden_pickaxe")
    c.fresh()
    p, row.seconds = c.run("mine_block", timeout=30.0, x=4, y=FEET, z=0)
    time.sleep(1.0)
    gone = c.w.is_block((4, FEET, 0), "air")
    got, ground = c.w.count("cobblestone"), c.w.items_on_ground()
    row.said, row.world = text_of(p), f"gone={gone} cobblestone={got} on_ground={ground}"
    row.ok = succeeded(p) and gone and got >= 1 and ground == 0


TRUNK = [(5, y, 0) for y in range(FEET, FEET + 6)]


@scenario("E8", "mine", "mine_block the base of a 6-log trunk",
          "every log mined is carried; any log left is named in the answer")
def e8(c: Ctx, row: Row) -> None:
    for cell in TRUNK:
        c.w.set_block(cell, "oak_log")
    c.fresh()
    p, row.seconds = c.run("mine_block", anyway=True, timeout=60.0, x=5, y=FEET, z=0)
    time.sleep(1.5)
    left = c.w.placed(TRUNK, "oak_log")
    got = c.w.count("oak_log")
    said = text_of(p)
    row.said, row.world = said, f"logs_left={left} carried={got}"
    row.ok = succeeded(p) and got == len(TRUNK) - left and (left == 0 or "left" in said.lower())


@scenario("E14", "mine", "mine_block stone floating 6 blocks up (unreachable)",
          "gives up with a FAILURE inside the mod's budget")
def e14(c: Ctx, row: Row) -> None:
    c.w.set_block((0, FEET + 6, 3), "stone")
    c.w.give("wooden_pickaxe")
    c.fresh()
    p, row.seconds = c.run("mine_block", timeout=75.0, x=0, y=FEET + 6, z=3)
    row.said, row.world = text_of(p), f"stone_there={c.w.is_block((0, FEET + 6, 3), 'stone')}"
    row.ok = p is not None and result_of(p).startswith("FAILURE")


def _mine_near(c: Ctx, row: Row) -> None:
    c.w.set_block((-2, FEET, 0), "stone")
    c.w.give("wooden_pickaxe")
    c.fresh()
    p, row.seconds = c.run("mine_block", timeout=20.0, x=-2, y=FEET, z=0)
    gone = c.w.is_block((-2, FEET, 0), "air")
    row.said, row.world = text_of(p), f"gone={gone}"
    row.ok = succeeded(p) and gone and row.seconds < 5


def _frontmost() -> str:
    """The app in front on macOS, read-only; "" where it cannot be asked."""
    if platform.system() != "Darwin":
        return ""
    ask = 'tell application "System Events" to get name of first application process whose frontmost is true'
    out = subprocess.run(["osascript", "-e", ask], capture_output=True, text=True, check=False)
    return out.stdout.strip()


@scenario("E-focus", "mine", "mine_block 2 blocks away with the game window unfocused",
          "SUCCESS in a couple of seconds")
def e_focus(c: Ctx, row: Row) -> None:
    front = _frontmost()
    if front.lower() == "java" and c.unfocus:
        subprocess.run(["osascript", "-e", 'tell application "Finder" to activate'], check=False)
        time.sleep(1.0)
        front = _frontmost()
    if not front or front.lower() == "java":
        row.said = "skipped: the game has the focus (pass --unfocus to move it away)"
        row.skipped = True
        return
    _mine_near(c, row)
    row.world += f" frontmost={front}"


@scenario("E-screen", "mine", "use_block on a crafting table, then mine_block",
          "the screen it opened is closed again, and the mining works at once")
def e_screen(c: Ctx, row: Row) -> None:
    c.w.set_block((2, FEET, 1), "crafting_table")
    c.fresh()
    used, _ = c.run("use_block", timeout=10.0, x=2, y=FEET, z=1)
    time.sleep(0.5)
    gui = bool((c.fresh().get("gui_state") or {}).get("is_open"))
    _mine_near(c, row)
    row.said = text_of(used) + " | " + row.said
    row.world += f" screen_left_open={gui}"
    row.ok = row.ok and not gui and "closed again" in text_of(used)


@scenario("U-lever", "use", "use_block on a lever 2 blocks away",
          "the lever is powered, and the answer says so")
def u_lever(c: Ctx, row: Row) -> None:
    c.w.set_block((2, FEET, 1), "lever[face=floor]")
    c.fresh()
    p, row.seconds = c.run("use_block", timeout=15.0, x=2, y=FEET, z=1)
    on = c.w.is_block((2, FEET, 1), "lever[powered=true]")
    row.said, row.world = text_of(p), f"powered={on}"
    row.ok = succeeded(p) and on and "powered is now true" in text_of(p)


@scenario("U-far", "use", "use_block on a lever 10 blocks away",
          "walks into reach first; the old skill clicked from where she stood and said SUCCESS")
def u_far(c: Ctx, row: Row) -> None:
    c.w.set_block((10, FEET, 0), "lever[face=floor]")
    c.fresh()
    p, row.seconds = c.run("use_block", timeout=30.0, x=10, y=FEET, z=0)
    on = c.w.is_block((10, FEET, 0), "lever[powered=true]")
    row.said, row.world = text_of(p), f"powered={on}"
    row.ok = succeeded(p) and on


# --- finding -----------------------------------------------------------------

@scenario("E9a", "find", "find_block log with only a half-cut tree: two logs floating 3-4 up",
          "an answer in under 20 s, not a livelock; every log it reached is carried")
def e9a(c: Ctx, row: Row) -> None:
    logs = [(4, FEET + 3, 0), (4, FEET + 4, 0)]
    for cell in logs:
        c.w.set_block(cell, "oak_log")
    c.fresh()
    p, row.seconds = c.run("find_block", timeout=30.0, block="log", count=5)
    time.sleep(1.0)
    gone = len(logs) - c.w.placed(logs, "oak_log")
    got = c.w.count("oak_log")
    row.said, row.world = text_of(p), f"mined={gone} carried={got}"
    row.ok = p is not None and row.seconds < 20 and got == gone


@scenario("E9u", "find", "find_block log with only logs floating 7-8 up (out of vanilla reach)",
          "FAILURE_NONE_REACHABLE in under 10 s")
def e9u(c: Ctx, row: Row) -> None:
    # 6 up is still in reach from the ground: vanilla measures 4.5 to the block's box, not its centre
    c.w.set_block((4, FEET + 7, 0), "oak_log")
    c.w.set_block((4, FEET + 8, 0), "oak_log")
    c.fresh()
    p, row.seconds = c.run("find_block", timeout=30.0, block="log", count=5)
    row.said, row.world = text_of(p), f"carried={c.w.count('oak_log')}"
    row.ok = result_of(p) == "FAILURE_NONE_REACHABLE" and row.seconds < 10


@scenario("E9b", "find", "find_block oak_log count=5, trees 10-12 blocks away",
          "SUCCESS with at least 5 logs carried")
def e9b(c: Ctx, row: Row) -> None:
    for x, z in ((10, 3), (-11, -2), (3, 11)):
        c.w.cmd(f"place feature minecraft:oak {x} {FEET} {z}")
    c.fresh()
    p, row.seconds = c.run("find_block", timeout=150.0, block="oak_log", count=5)
    time.sleep(1.0)
    got = c.w.count("oak_log")
    row.said, row.world = text_of(p), f"carried={got} on_ground={c.w.items_on_ground()}"
    row.ok = succeeded(p) and got >= 5


# --- crafting ----------------------------------------------------------------

@scenario("E10", "craft", "planks -> table -> sticks -> wooden_pickaxe, no table placed",
          "all four SUCCESS, the pickaxe is carried, the table set down is back in her pocket")
def e10(c: Ctx, row: Row) -> None:
    c.w.give("oak_log", 5)
    c.fresh()
    said = []
    last = None
    t0 = time.time()
    # quantity is the old meaning, crafts: 5 logs make 20 planks
    for item, n in (("oak_planks", 5), ("crafting_table", 1), ("stick", 1), ("wooden_pickaxe", 1)):
        last, _ = c.run("craft_item", timeout=40.0, item=item, quantity=n)
        said.append(f"{item}={result_of(last) or 'none'}")
        c.fresh()
    row.seconds = time.time() - t0
    got = c.w.count("wooden_pickaxe")
    table = c.w.count("crafting_table")
    left = c.w.find("crafting_table", (0, FEET, 0))
    row.said = ", ".join(said) + " | " + text_of(last)
    row.world = f"pickaxe={got} table_carried={table} tables_standing={len(left)}"
    row.ok = got == 1 and table == 1 and not left and all(s.endswith("=SUCCESS") for s in said)


@scenario("E10b", "craft", "wooden_pickaxe with a near table and a far one",
          "SUCCESS through the near table")
def e10b(c: Ctx, row: Row) -> None:
    c.w.set_block((2, FEET, 0), "crafting_table")
    c.w.set_block((-5, FEET, -5), "crafting_table")
    c.w.give("oak_planks", 3)
    c.w.give("stick", 2)
    c.fresh()
    p, row.seconds = c.run("craft_item", timeout=40.0, item="wooden_pickaxe", count=1)
    got = c.w.count("wooden_pickaxe")
    said = text_of(p)
    row.said, row.world = said, f"pickaxe={got}"
    row.ok = succeeded(p) and got == 1 and "(2, -57, 0)" in said


def _unlearned(c: Ctx, row: Row, steps: list[tuple[str, int]]) -> list[str]:
    """Craft with an empty recipe book, the way some modded servers leave it."""
    c.w.cmd(f"recipe take {c.w.player} *")
    c.fresh()
    said = []
    t0 = time.time()
    for item, n in steps:
        p, _ = c.run("craft_item", timeout=60.0, item=item, count=n)
        said.append(f"{item}={result_of(p) or 'none'}")
        row.said = text_of(p)
        # picking things up unlocks recipes: the next one has to be unknown too
        c.w.cmd(f"recipe take {c.w.player} *")
        c.fresh()
    row.seconds = time.time() - t0
    return said


@scenario("E-norecipe", "craft", "planks -> table -> sticks -> wooden_pickaxe with no recipe unlocked",
          "all four SUCCESS, laid in the grid by hand, nothing lost")
def e_norecipe(c: Ctx, row: Row) -> None:
    c.w.give("oak_log", 3)
    said = _unlearned(c, row, [("oak_planks", 12), ("crafting_table", 1), ("stick", 4), ("wooden_pickaxe", 1)])
    left = {i: c.w.count(i) for i in ("oak_log", "oak_planks", "stick", "wooden_pickaxe", "crafting_table")}
    row.said, row.world = ", ".join(said) + " | " + row.said, str(left)
    # 12 planks - 4 table - 2 sticks - 3 pickaxe = 3; 4 sticks - 2 = 2
    row.ok = all(x.endswith("=SUCCESS") for x in said) and left == {
        "oak_log": 0, "oak_planks": 3, "stick": 2, "wooden_pickaxe": 1, "crafting_table": 1}


@scenario("E-norecipe-n", "craft", "8 of 20 planks, then 33 torches, with no recipe unlocked",
          "only what was asked, over more than one grid, and the rest of the stacks kept")
def e_norecipe_n(c: Ctx, row: Row) -> None:
    c.w.give("oak_log", 5)
    c.w.give("coal", 20)
    c.w.give("stick", 20)
    said = _unlearned(c, row, [("planks", 8), ("torch", 68)])
    left = {i: c.w.count(i) for i in ("oak_log", "oak_planks", "torch", "coal", "stick")}
    row.said, row.world = ", ".join(said) + " | " + row.said, str(left)
    row.ok = all(x.endswith("=SUCCESS") for x in said) and left == {
        "oak_log": 3, "oak_planks": 8, "torch": 68, "coal": 3, "stick": 3}


@scenario("E-norecipe-none", "craft", "bedrock, which nothing makes, with no recipe unlocked",
          "FAILURE_NO_RECIPE")
def e_norecipe_none(c: Ctx, row: Row) -> None:
    said = _unlearned(c, row, [("bedrock", 1)])
    row.ok = said == ["bedrock=FAILURE_NO_RECIPE"]


@scenario("V-shot", "vision", "request_screenshot", "a jpeg 640 wide, under 200 kB, in under a second")
def v_shot(c: Ctx, row: Row) -> None:
    c.fresh()
    p, row.seconds = c.run("request_screenshot", timeout=10.0)
    data = base64.b64decode(str(((p or {}).get("details") or {}).get("data") or ""))
    row.said = result_of(p)
    row.world = f"{len(data)} bytes, starts {data[:3].hex()}"
    row.ok = succeeded(p) and data[:3].hex() == "ffd8ff" and len(data) < 200_000 and row.seconds < 1.0


@scenario("E-slab", "craft", "3 oak_planks, no table: is oak_slab offered as 2x2?",
          "oak_slab is not in craftable_2x2 (it is three planks in a row)")
def e_slab(c: Ctx, row: Row) -> None:
    c.w.give("oak_planks", 3)
    state = c.fresh()
    ctx = ((state.get("inventory") or {}).get("context") or {})
    names = [str(i.get("item", "")).split(":")[-1] for i in ctx.get("craftable_2x2") or []]
    p, row.seconds = c.run("craft_item", timeout=15.0, item="oak_slab", count=1)
    row.said = f"craftable_2x2={names} craft: {text_of(p)}"
    row.world = f"slab={c.w.count('oak_slab')}"
    row.ok = "oak_slab" not in names and result_of(p) == "FAILURE_NO_TABLE" and c.w.count("oak_slab") == 0


@scenario("E-count", "craft", "craft_item stick count=5 with 4 oak_planks",
          "count is items: two crafts, 8 sticks, all four planks used")
def e_count(c: Ctx, row: Row) -> None:
    c.w.give("oak_planks", 4)
    c.fresh()
    p, row.seconds = c.run("craft_item", timeout=30.0, item="stick", count=5)
    sticks, planks = c.w.count("stick"), c.w.count("oak_planks")
    row.said, row.world = text_of(p), f"stick={sticks} planks={planks}"
    row.ok = succeeded(p) and sticks == 8 and planks == 0


@scenario("E-short", "craft", "wooden_pickaxe with 1 plank, 2 sticks and a table in the pocket",
          "FAILURE_MISSING_INGREDIENTS naming planks and how many; nothing set down")
def e_short(c: Ctx, row: Row) -> None:
    c.w.give("oak_planks", 1)
    c.w.give("stick", 2)
    c.w.give("crafting_table", 1)
    c.fresh()
    p, row.seconds = c.run("craft_item", timeout=30.0, item="wooden_pickaxe", count=1)
    said = text_of(p)
    left = c.w.find("crafting_table", (0, FEET, 0))
    row.said, row.world = said, f"table_carried={c.w.count('crafting_table')} standing={len(left)}"
    row.ok = result_of(p) == "FAILURE_MISSING_INGREDIENTS" and "short of 2 planks (you have 1)" in said and not left


@scenario("E-walk", "craft", "wooden_pickaxe with the only table 12 blocks away",
          "walks to it and crafts")
def e_walk(c: Ctx, row: Row) -> None:
    c.w.set_block((12, FEET, 0), "crafting_table")
    c.w.give("oak_planks", 3)
    c.w.give("stick", 2)
    c.fresh()
    p, row.seconds = c.run("craft_item", timeout=40.0, item="wooden_pickaxe", count=1)
    got = c.w.count("wooden_pickaxe")
    row.said, row.world = text_of(p), f"pickaxe={got}"
    row.ok = succeeded(p) and got == 1


@scenario("E-notable", "craft", "wooden_pickaxe with the ingredients, no table near or carried",
          "FAILURE_NO_TABLE saying a table takes 4 planks")
def e_notable(c: Ctx, row: Row) -> None:
    c.w.give("oak_planks", 3)
    c.w.give("stick", 2)
    c.fresh()
    p, row.seconds = c.run("craft_item", timeout=20.0, item="wooden_pickaxe", count=1)
    said = text_of(p)
    row.said, row.world = said, f"pickaxe={c.w.count('wooden_pickaxe')}"
    row.ok = result_of(p) == "FAILURE_NO_TABLE" and "4 planks" in said


@scenario("E-locked", "craft", "wooden_pickaxe whose recipe she has not unlocked, at a table",
          "SUCCESS: laid in the grid by hand")
def e_locked(c: Ctx, row: Row) -> None:
    c.w.set_block((2, FEET, 0), "crafting_table")
    c.w.give("oak_planks", 3)
    c.w.give("stick", 2)
    c.w.cmd(f"recipe take {c.w.player} minecraft:wooden_pickaxe")
    try:
        c.fresh()
        p, row.seconds = c.run("craft_item", timeout=40.0, item="wooden_pickaxe", count=1)
    finally:
        c.w.cmd(f"recipe give {c.w.player} minecraft:wooden_pickaxe")
    row.said, row.world = text_of(p), f"pickaxe={c.w.count('wooden_pickaxe')}"
    row.ok = succeeded(p) and c.w.count("wooden_pickaxe") == 1



# --- smelting ----------------------------------------------------------------

@scenario("S-smelt", "smelt", "smelt 3 raw_iron with coal, the furnace only in the pocket",
          "3 iron_ingot, the furnace set down and picked back up")
def s_smelt(c: Ctx, row: Row) -> None:
    c.w.give("raw_iron", 3)
    c.w.give("coal", 2)
    c.w.give("furnace", 1)
    c.w.give("wooden_pickaxe", 1)
    c.fresh()
    p, row.seconds = c.run("smelt_item", timeout=160.0, item="raw_iron", count=3)
    got = {i: c.w.count(i) for i in ("iron_ingot", "raw_iron", "coal", "furnace")}
    left = c.w.find("furnace", (0, FEET, 0))
    row.said = text_of(p)
    row.world = " ".join(f"{k}={v}" for k, v in got.items()) + f" standing={len(left)}"
    row.ok = succeeded(p) and got == {"iron_ingot": 3, "raw_iron": 0, "coal": 1, "furnace": 1} and not left


@scenario("S-fuel", "smelt", "smelt 1 raw_iron at a furnace 4 away, carrying coal and planks",
          "one plank burns, not a coal; the rest comes back")
def s_fuel(c: Ctx, row: Row) -> None:
    c.w.set_block((4, FEET, 0), "furnace")
    c.w.give("raw_iron", 1)
    c.w.give("coal", 2)
    c.w.give("oak_planks", 3)
    c.fresh()
    p, row.seconds = c.run("smelt_item", timeout=60.0, item="raw_iron", count=1)
    got = {i: c.w.count(i) for i in ("iron_ingot", "coal", "oak_planks")}
    inside = c.w.contents((4, FEET, 0))
    row.said = text_of(p)
    row.world = " ".join(f"{k}={v}" for k, v in got.items()) + f" furnace={inside}"
    row.ok = succeeded(p) and got == {"iron_ingot": 1, "coal": 2, "oak_planks": 2} and not inside


@scenario("S-busy-furnace", "smelt", "smelt raw_iron at a furnace already smelting raw_gold",
          "FAILURE_FURNACE_BUSY; the gold stays, her iron stays with her")
def s_busy_furnace(c: Ctx, row: Row) -> None:
    c.w.set_block((3, FEET, 0), 'furnace{Items:[{Slot:0b,id:"minecraft:raw_gold",count:3}]}')
    c.w.give("raw_iron", 2)
    c.w.give("coal", 1)
    c.fresh()
    p, row.seconds = c.run("smelt_item", timeout=40.0, item="raw_iron", count=2)
    inside = c.w.contents((3, FEET, 0))
    row.said = text_of(p)
    row.world = f"furnace={inside} raw_iron={c.w.count('raw_iron')}"
    row.ok = result_of(p) == "FAILURE_FURNACE_BUSY" and inside == {"raw_gold": 3} and c.w.count("raw_iron") == 2


@scenario("S-nofuel", "smelt", "smelt raw_iron carrying nothing that burns",
          "FAILURE_NO_FUEL before walking anywhere")
def s_nofuel(c: Ctx, row: Row) -> None:
    c.w.set_block((4, FEET, 0), "furnace")
    c.w.give("raw_iron", 2)
    c.fresh()
    p, row.seconds = c.run("smelt_item", timeout=20.0, item="raw_iron", count=2)
    row.said, row.world = text_of(p), f"raw_iron={c.w.count('raw_iron')}"
    row.ok = result_of(p) == "FAILURE_NO_FUEL" and row.seconds < 3


# --- chests ------------------------------------------------------------------

CHEST = (6, FEET, 2)


@scenario("C-store", "chest", "store_item cobblestone count=5 with 10 carried, chest 6 away",
          "exactly 5 in the chest, 5 still carried, the screen closed")
def c_store(c: Ctx, row: Row) -> None:
    c.w.set_block(CHEST, "chest")
    c.w.give("cobblestone", 10)
    c.w.give("stone_pickaxe", 1)
    c.fresh()
    p, row.seconds = c.run("store_item", timeout=40.0, item="cobblestone", count=5)
    inside = c.w.contents(CHEST)
    gui = bool((c.fresh().get("gui_state") or {}).get("is_open"))
    row.said = text_of(p)
    row.world = f"chest={inside} carried={c.w.count('cobblestone')} pickaxe={c.w.count('stone_pickaxe')} gui={gui}"
    row.ok = succeeded(p) and inside == {"cobblestone": 5} and c.w.count("cobblestone") == 5 and not gui


@scenario("C-retrieve", "chest", "retrieve_item iron_ingot count=4 from a chest with 12 and some dirt",
          "4 taken, 8 left, the dirt untouched")
def c_retrieve(c: Ctx, row: Row) -> None:
    c.w.set_block(CHEST, 'chest{Items:[{Slot:0b,id:"minecraft:iron_ingot",count:10},'
                  '{Slot:1b,id:"minecraft:dirt",count:3},{Slot:5b,id:"minecraft:iron_ingot",count:2}]}')
    c.fresh()
    p, row.seconds = c.run("retrieve_item", timeout=40.0, item="iron_ingot", count=4)
    inside = c.w.contents(CHEST)
    row.said = text_of(p)
    row.world = f"chest={inside} carried={c.w.count('iron_ingot')}"
    row.ok = succeeded(p) and inside == {"iron_ingot": 8, "dirt": 3} and c.w.count("iron_ingot") == 4


@scenario("C-view", "chest", "view_container on a barrel 6 away",
          "SUCCESS listing what it holds, nothing moved")
def c_view(c: Ctx, row: Row) -> None:
    c.w.set_block(CHEST, 'barrel{Items:[{Slot:3b,id:"minecraft:bread",count:7},'
                  '{Slot:4b,id:"minecraft:dirt",count:3}]}')
    c.fresh()
    p, row.seconds = c.run("view_container", timeout=40.0)
    said = text_of(p)
    inside = c.w.contents(CHEST)
    row.said, row.world = said, f"barrel={inside}"
    row.ok = (succeeded(p) and "the barrel at (6, -57, 2)" in said and "7 bread" in said and "3 dirt" in said
              and inside == {"bread": 7, "dirt": 3})


@scenario("C-none", "chest", "store_item with no chest within 32 blocks",
          "FAILURE_NO_CONTAINER, nothing thrown away")
def c_none(c: Ctx, row: Row) -> None:
    c.w.give("cobblestone", 4)
    c.fresh()
    p, row.seconds = c.run("store_item", timeout=20.0, item="cobblestone")
    row.said, row.world = text_of(p), f"carried={c.w.count('cobblestone')}"
    row.ok = result_of(p) == "FAILURE_NO_CONTAINER" and c.w.count("cobblestone") == 4


# --- the protocol ------------------------------------------------------------

def _hunger(c: Ctx, below: int) -> int:
    """Drain food to `below` or less: the effect burns saturation first, then food."""
    c.w.cmd(f"effect give {c.w.player} hunger 60 99 true")
    deadline = time.time() + 40
    food = 20
    while time.time() < deadline:
        food = int(((c.fresh(0.3).get("player") or {}).get("food")) or 20)
        if food <= below:
            break
    c.w.cmd(f"effect clear {c.w.player} hunger")
    return food


@scenario("E11", "protocol", "idle and hungry (food <= 13) with bread",
          "she eats, and no answer is broadcast that nobody asked for")
def e11(c: Ctx, row: Row) -> None:
    before = _hunger(c, 13)
    c.w.give("bread", 5)
    t0 = time.time()
    time.sleep(15.0)
    after = int(((c.fresh().get("player") or {}).get("food")) or 0)
    packets = c.mod.since(t0)
    unsolicited = [p for p in packets if p.get("status") in ("FINISHED", "IDLE", "INTERRUPTED")]
    reflexes = [p for p in packets if p.get("type") == "reflex"]
    row.seconds = 15.0
    row.said = (f"unsolicited={[p.get('action') for p in unsolicited]} "
                f"reflex_events={len(reflexes)}")
    row.world = f"food {before} -> {after}"
    row.ok = not unsolicited and after > before


@scenario("E12", "protocol", "move_to 20 blocks, then chat after 1 s",
          "the walk still arrives; the chat line does not stop it")
def e12(c: Ctx, row: Row) -> None:
    t0 = c.mod.send("move_to", x=20, y=FEET, z=0)
    walk_id = c.mod.last_id
    time.sleep(1.0)
    c.mod.send("chat", message="just walking past")
    p = c.mod.wait_finished(t0, 45.0, rid=walk_id)
    row.seconds = time.time() - t0
    time.sleep(1.2)
    x = c.fresh()["player"]["position"]["x"]
    row.said, row.world = text_of(p), f"x={x:.1f}"
    row.ok = succeeded(p) and x >= 19


@scenario("E-prefix", "protocol", "chat starting with the Baritone prefix",
          "refused while Baritone is installed, sent otherwise; never eaten silently")
def e_prefix(c: Ctx, row: Row) -> None:
    c.fresh()
    probe = "#phase8-probe"
    log = ROOT / "run-server" / "server.log"
    mark = log.stat().st_size if log.exists() else 0
    p, row.seconds = c.run("chat", message=probe)
    time.sleep(1.0)
    with log.open("rb") as f:
        f.seek(mark)
        delivered = probe.encode() in f.read()
    said = text_of(p)
    if (c.mod.handshake or {}).get("baritone_installed"):
        row.said, row.world = said, f"reached_server={delivered}"
        row.ok = result_of(p) == "FAILURE_BARITONE_PREFIX" and not delivered
    else:
        row.said, row.world = said, f"reached_server={delivered}"
        row.ok = succeeded(p) and delivered


@scenario("E13", "protocol", "check_death_log", "a real answer with a readable message")
def e13(c: Ctx, row: Row) -> None:
    t0 = c.mod.send("check_death_log")
    rid = c.mod.last_id
    p = c.mod.wait_for(t0, lambda q: q.get("id") == rid or "error" in q or q.get("result") == "death_log", 5.0)
    row.seconds = time.time() - t0
    row.said = json.dumps(p)[:160] if p else "(no answer)"
    row.world = "-"
    row.ok = bool(p) and "status" in p and bool(p.get("message"))


# --- movement ----------------------------------------------------------------

@scenario("M-range", "move", "move_to 12 blocks away with range 4",
          "stops within 4 blocks of the target, and says so")
def m_range(c: Ctx, row: Row) -> None:
    c.fresh()
    p, row.seconds = c.run("move_to", timeout=40.0, x=12, y=FEET, z=0, range=4)
    x, _, z = c.w.pos()
    d = ((x - 12.5) ** 2 + (z - 0.5) ** 2) ** 0.5
    row.said, row.world = text_of(p), f"x={x:.1f} distance={d:.1f}"
    row.ok = succeeded(p) and d <= 4.6 and x < 10.5


def _pen(c: Ctx, door: str) -> None:
    """A 5x5 stone pen at x 4..8, z -2..2, two high, roofed, a door in the middle of its west wall."""
    c.w.fill((4, FEET, -2), (8, FEET + 2, 2), "stone")
    c.w.fill((5, FEET, -1), (7, FEET + 1, 1), "air")
    c.w.set_block((4, FEET, 0), f"{door}[facing=east,half=lower]")
    c.w.set_block((4, FEET + 1, 0), f"{door}[facing=east,half=upper]")


@scenario("M-door", "move", "move_to inside a roofed stone pen whose only way in is a closed oak door",
          "opens the door, walks in and shuts it behind her; the door and every wall block still there")
def m_door(c: Ctx, row: Row) -> None:
    _pen(c, "oak_door")
    c.w.give("stone_pickaxe", 1)
    c.fresh()
    p, row.seconds = c.run("move_to", timeout=40.0, x=6, y=FEET, z=0)
    x, _, z = c.w.pos()
    door = c.w.is_block((4, FEET, 0), "oak_door")
    walls = c.w.placed([(4, FEET, -2), (4, FEET, 2), (4, FEET + 1, 1), (4, FEET + 1, -1), (4, FEET, 1), (4, FEET, -1)],
                       "stone")
    shut = c.w.is_block((4, FEET, 0), "oak_door[open=false]")
    row.said, row.world = text_of(p), f"x={x:.1f} z={z:.1f} door={door} shut={shut} walls={walls}/6"
    row.ok = succeeded(p) and 5 <= x < 8 and door and walls == 6 and "door" in text_of(p) and shut


@scenario("M-glass", "move", "move_to into a stone cell whose side facing her is glass, pickaxe carried",
          "digs through stone, never the glass")
def m_glass(c: Ctx, row: Row) -> None:
    c.w.fill((9, FEET, -1), (11, FEET + 2, 1), "stone")
    c.w.fill((10, FEET, 0), (10, FEET + 1, 0), "air")
    c.w.set_block((9, FEET, 0), "glass")
    c.w.set_block((9, FEET + 1, 0), "glass")
    c.w.give("stone_pickaxe", 1)
    c.fresh()
    p, row.seconds = c.run("move_to", timeout=60.0, x=10, y=FEET, z=0)
    x, _, z = c.settled_pos()
    glass = c.w.placed([(9, FEET, 0), (9, FEET + 1, 0)], "glass")
    row.said, row.world = text_of(p), f"x={x:.1f} z={z:.1f} glass={glass}/2"
    row.ok = succeeded(p) and glass == 2 and int(x) == 10 and int(z) == 0


@scenario("M-gentle", "move", "move_to past a stone wall with a way round it, pickaxe in hand",
          "walks round: the wall is whole")
def m_gentle(c: Ctx, row: Row) -> None:
    c.w.fill((5, FEET, -5), (5, FEET + 1, 5), "stone")
    c.w.give("stone_pickaxe", 1)
    c.fresh()
    p, row.seconds = c.run("move_to", timeout=60.0, x=10, y=FEET, z=0)
    x, _, _ = c.w.pos()
    whole = c.w.placed([(5, y, z) for y in (FEET, FEET + 1) for z in range(-5, 6)], "stone")
    row.said, row.world = text_of(p), f"x={x:.1f} wall={whole}/22"
    row.ok = succeeded(p) and whole == 22 and x >= 8.5


@scenario("M-fence", "move", "move_to past a fence line with a way round it",
          "walks round: a fence is 1.5 high and no step to jump onto")
def m_fence(c: Ctx, row: Row) -> None:
    c.w.fill((5, FEET, -5), (5, FEET, 5), "oak_fence")
    c.fresh()
    p, row.seconds = c.run("move_to", timeout=60.0, x=10, y=FEET, z=0)
    x, _, _ = c.w.pos()
    whole = c.w.placed([(5, FEET, z) for z in range(-5, 6)], "oak_fence")
    row.said, row.world = text_of(p), f"x={x:.1f} fence={whole}/11"
    row.ok = succeeded(p) and x >= 8.5 and whole == 11 and row.seconds < 15


@scenario("M-nudge", "move", "move_to down a roofed corridor two shulkers block (entities the planner cannot see)",
          "steps aside once and tries again, then says she is stuck; no endless loop")
def m_nudge(c: Ctx, row: Row) -> None:
    c.w.fill((2, FEET, -1), (8, FEET + 2, 1), "stone")
    c.w.fill((2, FEET, 0), (8, FEET + 1, 0), "air")
    c.w.cmd("summon shulker 5 -57 0 {NoAI:1b}")
    c.w.cmd("summon shulker 5 -56 0 {NoAI:1b,NoGravity:1b}")
    c.fresh()
    p, row.seconds = c.run("move_to", timeout=60.0, x=10, y=FEET, z=0)
    said = text_of(p) + " | " + " / ".join((p or {}).get("log") or [])
    row.said, row.world = said, f"x={c.w.pos()[0]:.1f}"
    stuck = result_of(p).startswith("FAILURE") or "stuck" in text_of(p)
    row.ok = stuck and "stepped aside" in said and row.seconds < 40


@scenario("M-pit", "move", "move_to from the bottom of a 2-deep pit, a few blocks of dirt in her pocket",
          "pillars out on the dirt and gets there, well inside 30 s")
def m_pit(c: Ctx, row: Row) -> None:
    c.w.fill((0, FEET - 2, 0), (0, FEET - 1, 0), "air")
    c.w.cmd(f"tp {c.w.player} 0.5 {FEET - 2} 0.5")
    c.w.give("dirt", 8)
    c.fresh()
    p, row.seconds = c.run("move_to", timeout=100.0, x=-4, y=FEET, z=4)
    x, y, z = c.settled_pos()
    row.said, row.world = text_of(p), f"at ({x:.1f}, {y:.1f}, {z:.1f})"
    row.ok = row.seconds < 30 and succeeded(p) and y >= FEET
    c.w.restore_ground((0, 0, 0), (0, 0, 0))


@scenario("M-away", "move", "move_away 8 on open ground",
          "SUCCESS at least 60% of that away from where she stood")
def m_away(c: Ctx, row: Row) -> None:
    c.fresh()
    x0, _, z0 = c.w.pos()
    p, row.seconds = c.run("move_away", timeout=40.0, distance=8)
    x, _, z = c.w.pos()
    d = ((x - x0) ** 2 + (z - z0) ** 2) ** 0.5
    row.said, row.world = text_of(p), f"moved {d:.1f}"
    row.ok = succeeded(p) and d >= 4.8


@scenario("M-surface", "move", "go_to_surface from a pocket 5 blocks under the grass, pickaxe carried",
          "digs a staircase up and ends under open sky")
def m_surface(c: Ctx, row: Row) -> None:
    c.w.set_block((0, -62, 0), "air")
    c.w.set_block((0, -61, 0), "air")
    c.w.give("stone_pickaxe", 1)
    c.w.cmd(f"tp {c.w.player} 0.5 -62 0.5 0 0")
    try:
        c.fresh(2.0)
        p, row.seconds = c.run("go_to_surface", timeout=130.0)
        x, y, z = c.w.pos()
    finally:
        c.w.restore_ground((-8, 0, -8), (8, 0, 8))
    row.said, row.world = text_of(p), f"at ({x:.1f}, {y:.1f}, {z:.1f})"
    row.ok = succeeded(p) and y >= FEET - 0.01


@scenario("M-sky", "move", "go_to_surface standing in the open",
          "SUCCESS at once: already under the sky")
def m_sky(c: Ctx, row: Row) -> None:
    c.fresh()
    p, row.seconds = c.run("go_to_surface", timeout=20.0)
    row.said, row.world = text_of(p), ""
    row.ok = succeeded(p) and "already" in text_of(p) and row.seconds < 2


@scenario("D-down", "move", "mine_down 2 on open ground with a pickaxe",
          "two blocks lower")
def d_down(c: Ctx, row: Row) -> None:
    c.w.give("stone_pickaxe", 1)
    c.fresh()
    try:
        p, row.seconds = c.run("mine_down", timeout=30.0, depth=2)
        _, y, _ = c.w.pos()
    finally:
        c.w.restore_ground((-2, 0, -2), (2, 0, 2))
    row.said, row.world = text_of(p), f"y={y:.1f}"
    row.ok = succeeded(p) and abs(y - (FEET - 2)) < 0.01


@scenario("D-lava", "move", "mine_down 3 with lava two blocks under her feet",
          "FAILURE_DANGER before breaking anything; she stays where she stood")
def d_lava(c: Ctx, row: Row) -> None:
    c.w.give("stone_pickaxe", 1)
    c.w.set_block((0, -59, 0), "lava")
    c.fresh()
    try:
        p, row.seconds = c.run("mine_down", timeout=30.0, depth=3)
        _, y, _ = c.w.pos()
        grass = c.w.is_block((0, GROUND, 0), "grass_block")
    finally:
        c.w.restore_ground((-2, 0, -2), (2, 0, 2))
    row.said, row.world = text_of(p), f"y={y:.1f} grass_kept={grass}"
    row.ok = result_of(p) == "FAILURE_DANGER" and grass and abs(y - FEET) < 0.01


@scenario("E16", "move", "pillar_up 3 with cobblestone", "SUCCESS, three blocks higher")
def e16(c: Ctx, row: Row) -> None:
    c.w.give("cobblestone", 16)
    c.fresh()
    p, row.seconds = c.run("pillar_up", timeout=20.0, height=3, block="cobblestone")
    time.sleep(1.0)
    y = c.fresh()["player"]["position"]["y"]
    row.said, row.world = text_of(p), f"y={y:.1f}"
    row.ok = succeeded(p) and y >= FEET + 3 - 0.1


@scenario("E17", "move", "bridge NORTH 5 on flat ground (no edge)",
          "a FAILURE quickly, not a walk backwards forever")
def e17(c: Ctx, row: Row) -> None:
    c.w.give("cobblestone", 16)
    c.fresh()
    p, row.seconds = c.run("bridge", timeout=30.0, direction="NORTH", count=5)
    z = c.fresh()["player"]["position"]["z"]
    row.said, row.world = text_of(p), f"z={z:.1f}"
    row.ok = p is not None and result_of(p).startswith("FAILURE") and row.seconds < 10


@scenario("E-flee", "protocol", "hit down to 5 health by a zombie, with no weapon",
          "a flee reflex, and she ends up well away from the zombie")
def e_flee(c: Ctx, row: Row) -> None:
    c.w.cmd(f"summon zombie 2 {FEET} 0 {{NoAI:1b}}")
    t0 = time.time()
    # one blow: split in two, full saturation regenerates her back over 6 in between.
    # easy difficulty scales a mob's hit to min(x/2 + 1, x): 28 lands as 15, leaving 5
    c.w.cmd(f"damage {c.w.player} 28 minecraft:mob_attack by @e[type=zombie,limit=1,sort=nearest]")
    fled = c.mod.wait_for(t0, lambda q: q.get("type") == "reflex" and q.get("reflex") == "flee"
                          and q.get("event") == "finished", 30.0)
    row.seconds = time.time() - t0
    x, _, z = c.fresh()["player"]["position"].values()
    away = ((x - 2.5) ** 2 + (z - 0.5) ** 2) ** 0.5
    c.w.cmd("kill @e[type=zombie]")
    row.said = (fled or {}).get("message", "(no flee reflex)")
    row.world = f"{away:.1f} blocks from the zombie"
    row.ok = fled is not None and away >= 12


# --- items ---
@scenario("E-match", "items", "discard_item stone, carrying stone tools and cobblestone",
          "only the 5 stone go; tools and cobblestone stay")
def e_match(c: Ctx, row: Row) -> None:
    for item, n in (("stone_pickaxe", 1), ("stone_sword", 1), ("cobblestone", 16), ("stone", 5)):
        c.w.give(item, n)
    c.fresh()
    p, row.seconds = c.run("discard_item", timeout=15.0, item="stone")
    kept = {i: c.w.count(i) for i in ("stone", "stone_pickaxe", "stone_sword", "cobblestone")}
    row.said, row.world = text_of(p), " ".join(f"{k}={v}" for k, v in kept.items())
    row.ok = kept == {"stone": 0, "stone_pickaxe": 1, "stone_sword": 1, "cobblestone": 16}


# --- seeing ------------------------------------------------------------------

@scenario("E-sight", "sight", "a tree 7 blocks away, iron ore 12 away, a table 3.6 away",
          "the state names the log and the ore with coordinates")
def e_sight(c: Ctx, row: Row) -> None:
    for y in range(FEET, FEET + 5):
        c.w.set_block((7, y, 0), "oak_log")
    c.w.set_block((-3, FEET, 2), "crafting_table")
    c.w.set_block((12, FEET, -3), "iron_ore")
    state = c.fresh(2.5)
    seen = _named_blocks(state)
    row.said = "names: " + ", ".join(sorted(seen))
    row.world = "oak_log at 7m, iron_ore at 12m"
    row.ok = "oak_log" in seen and "iron_ore" in seen


@scenario("S-scan", "sight", "scan iron_ore radius 64 with the ore 40 blocks away",
          "SUCCESS naming the ore's coordinates, beyond what the state covers")
def s_scan(c: Ctx, row: Row) -> None:
    c.w.cmd("forceload add 32 -16 48 16")
    c.w.set_block((40, FEET, 3), "iron_ore")
    # a nearer ore of another kind: a scan for iron must not name it
    c.w.set_block((0, -61, 5), "diamond_ore")
    c.fresh()
    p, row.seconds = c.run("scan", block="iron_ore", radius=64)
    said = text_of(p)
    c.w.set_block((40, FEET, 3), "air")
    c.w.set_block((0, -61, 5), "stone")
    c.w.cmd("forceload remove 32 -16 48 16")
    row.said, row.world = said, "iron_ore at (40, -57, 3), diamond_ore at (0, -61, 5)"
    row.ok = succeeded(p) and "(40, -57, 3)" in said and "(0, -61, 5)" not in said


@scenario("S-busy", "sight", "scan while move_to 20 blocks runs",
          "scan answers, and the walk still arrives")
def s_busy(c: Ctx, row: Row) -> None:
    c.w.set_block((-5, FEET, -5), "crafting_table")
    c.fresh()
    t0 = c.mod.send("move_to", x=20, y=FEET, z=0)
    walk = c.mod.last_id
    time.sleep(0.6)
    scan, _ = c.run("scan", block="crafting_table", radius=32)
    arrived = c.mod.wait_finished(t0, 60, rid=walk)
    x = float(((c.fresh().get("player") or {}).get("position") or {}).get("x", 0))
    row.seconds = time.time() - t0
    row.said = f"scan: {text_of(scan)} | walk: {text_of(arrived)}"
    row.world = f"x={x:.1f}"
    row.ok = succeeded(scan) and succeeded(arrived) and x >= 19


@scenario("S-night", "sight", "state at midnight",
          "the world says night, and the time line reaches her")
def s_night(c: Ctx, row: Row) -> None:
    c.w.cmd("time set midnight")
    try:
        state = c.fresh(2.5)
    finally:
        c.w.cmd("time set noon")
    world = state.get("world") or {}
    row.said = json.dumps(world)[:120]
    row.world = "time set midnight"
    row.ok = world.get("is_night") is True and 17000 <= int(world.get("time_of_day", 0)) <= 19000


def _named_blocks(state: Packet) -> set:
    """Every block kind the state places at a coordinate, wherever the mod put it."""
    names = set()
    for b in ((state.get("lidar") or {}).get("blocks") or []):
        names.add(str(b.get("name", "")).split(":")[-1])
    for kind, info in (state.get("resources") or {}).items():
        if isinstance(info, dict) and info.get("nearest"):
            names.add(str(kind).split(":")[-1])
    return names


# --- the server says no --------------------------------------------------------
# spawn protection is the server refusing her where the client has no way to know:
# the client places or breaks at once, as a prediction, and only the server's answer
# says whether it stayed. Run these through tools/live/proxy.py too: with ping, a
# check that reads the prediction reports the block as placed.

@scenario("P-place", "protect", "place_block 2 blocks away where the server refuses her (spawn protection)",
          "not SUCCESS, and nothing placed")
def p_place(c: Ctx, row: Row) -> None:
    c.w.give("cobblestone", 16)
    c.w.protect((0, FEET, 0))
    c.fresh()
    p, row.seconds = c.run("place_block", timeout=30.0, x=2, y=FEET, z=0, block="cobblestone")
    placed = c.w.is_block((2, FEET, 0), "cobblestone")
    row.said, row.world = text_of(p), f"placed={placed}"
    row.ok = not placed and result_of(p) == "FAILURE_NOT_PLACED"


@scenario("P-mine", "protect", "mine_block stone 2 blocks away where the server refuses her",
          "FAILURE_PROTECTED once the server put it back three times; the stone still there")
def p_mine(c: Ctx, row: Row) -> None:
    # a cell no other scenario digs: vanilla only checks the protection when a dig starts, and a
    # stop for the cell dug last is finished without looking (ServerPlayerGameMode, bytecode)
    cell = (-2, FEET, -3)
    c.w.set_block(cell, "stone")
    c.w.give("stone_pickaxe", 1)
    c.w.protect((0, FEET, 0))
    c.fresh()
    p, row.seconds = c.run("mine_block", timeout=70.0, x=cell[0], y=cell[1], z=cell[2])
    stone = c.w.is_block(cell, "stone")
    row.said, row.world = text_of(p), f"stone_kept={stone}"
    row.ok = stone and result_of(p) == "FAILURE_PROTECTED" and row.seconds < 30


@scenario("P-build", "protect", "build a row of 3 cobblestone where the server refuses her",
          "nothing built, and the answer says so")
def p_build(c: Ctx, row: Row) -> None:
    c.w.give("cobblestone", 16)
    c.w.protect((0, FEET, 0))
    c.fresh()
    p, row.seconds = c.run("build", timeout=620.0, origin={"x": 1, "y": FEET, "z": 2},
                           ops=[{"op": "fill", "from": [0, 0, 0], "to": [2, 0, 0], "block": "cobblestone"}])
    placed = c.w.placed([(1, FEET, 2), (2, FEET, 2), (3, FEET, 2)], "cobblestone")
    row.said, row.world = text_of(p), f"placed {placed}/3"
    row.ok = placed == 0 and result_of(p) == "FAILURE_PROTECTED_LAND"


# --- a fight that goes nowhere ---------------------------------------------------

def _defends(c: Ctx, t0: float) -> list[Packet]:
    return [q for q in c.mod.since(t0) if q.get("type") == "reflex" and q.get("reflex") == "defend"]


def _unreachable_fight(c: Ctx, row: Row, zombie: tuple[int, int, int], tags: str = "") -> None:
    zx, zy, zz = zombie
    if zy > FEET:
        c.w.fill((zx, FEET, zz), (zx, zy - 1, zz), "stone")
    c.w.cmd(f"summon zombie {zx + 0.5} {zy} {zz + 0.5} {{NoAI:1b,PersistenceRequired:1b{tags}}}")
    c.w.give("iron_sword", 1)
    c.fresh()
    hit = f"damage {c.w.player} 2 minecraft:mob_attack by @e[type=zombie,limit=1,sort=nearest]"
    t0 = time.time()
    c.w.cmd(hit)
    ended = c.mod.wait_for(t0, lambda q: q.get("type") == "reflex" and q.get("reflex") == "defend"
                           and q.get("event") == "finished", 60.0)
    fight = time.time() - t0
    # the same zombie again, inside the cooldown: no second fight, and a walk goes through untouched
    t1 = time.time()
    c.w.cmd(hit)
    walk, _ = c.run("move_to", timeout=40.0, x=zx - 10, y=FEET, z=zz + 6)
    time.sleep(1.0)
    again = [q for q in _defends(c, t1) if q.get("event") == "started"]
    c.w.cmd("kill @e[type=zombie]")
    row.seconds = fight
    row.said = (ended or {}).get("message", "(the fight never ended)") + " | " + text_of(walk)
    row.world = f"fight {fight:.1f} s, fights started again: {len(again)}"
    row.ok = ended is not None and fight < 50 and not again and succeeded(walk)


@scenario("T-high", "fight", "hit by an invulnerable zombie 2 blocks away (every blow lands, none hurts)",
          "the fight ends by itself; the zombie is left alone after that and a walk goes through")
def t_high(c: Ctx, row: Row) -> None:
    _unreachable_fight(c, row, (2, FEET, 0), ",Invulnerable:1b")


@scenario("T-far", "fight", "hit by a zombie on a pillar 5 up, 8 away (no way up)",
          "the chase gives up by itself; the zombie is left alone after that and a walk goes through")
def t_far(c: Ctx, row: Row) -> None:
    _unreachable_fight(c, row, (8, FEET + 5, 0))


# --- knowing what hurt her ------------------------------------------------------------

def _hurts(c: Ctx, t0: float, wait: float = 2.0) -> list[Packet]:
    """The combat packets since t0, once the blow has had time to be told."""
    time.sleep(wait)
    return [q for q in c.mod.since(t0) if q.get("type") == "combat"]


@scenario("H-fall", "hurt", "3 fall damage, a zombie standing right next to her",
          "one combat packet: source environment, cause minecraft:fall, nobody blamed")
def h_fall(c: Ctx, row: Row) -> None:
    c.w.cmd("kill @e[type=zombie]")
    c.w.cmd(f"summon zombie 1.5 {FEET} 0.5 {{NoAI:1b,PersistenceRequired:1b}}")
    c.fresh()
    t0 = time.time()
    c.w.cmd(f"damage {c.w.player} 3 minecraft:fall")
    hurts = _hurts(c, t0)
    c.w.cmd("kill @e[type=zombie]")
    first = hurts[0] if hurts else {}
    row.said = json.dumps(hurts)[:300]
    row.world = f"{len(hurts)} combat packet(s)"
    row.ok = (len(hurts) == 1 and first.get("source") == "environment" and "by" not in first
              and (first.get("cause") or {}).get("id") == "minecraft:fall" and first.get("damage", 0) > 0)


@scenario("H-mob", "hurt", "one blow dealt in a zombie's name",
          "one combat packet: source mob, by a zombie, cause minecraft:mob_attack")
def h_mob(c: Ctx, row: Row) -> None:
    c.w.cmd("kill @e[type=zombie]")
    c.w.cmd(f"summon zombie 2.5 {FEET} 0.5 {{NoAI:1b,PersistenceRequired:1b,Invulnerable:1b}}")
    c.fresh()
    t0 = time.time()
    c.w.cmd(f"damage {c.w.player} 2 minecraft:mob_attack by @e[type=zombie,limit=1,sort=nearest]")
    hurts = _hurts(c, t0)
    c.w.cmd("kill @e[type=zombie]")
    first = hurts[0] if hurts else {}
    row.said = json.dumps(hurts)[:300]
    row.world = f"{len(hurts)} combat packet(s)"
    row.ok = (len(hurts) == 1 and first.get("source") == "mob"
              and (first.get("by") or {}).get("type_id") == "minecraft:zombie"
              and (first.get("cause") or {}).get("id") == "minecraft:mob_attack")


@scenario("H-arrow", "hurt", "an arrow shot in a skeleton's name",
          "one combat packet: source mob, by the skeleton, cause minecraft:arrow")
def h_arrow(c: Ctx, row: Row) -> None:
    c.w.cmd("kill @e[type=skeleton]")
    c.w.cmd(f"summon skeleton 6.5 {FEET} 0.5 {{NoAI:1b,PersistenceRequired:1b,Invulnerable:1b}}")
    c.fresh()
    t0 = time.time()
    c.w.cmd(f"damage {c.w.player} 2 minecraft:arrow by @e[type=skeleton,limit=1,sort=nearest]")
    hurts = _hurts(c, t0)
    c.w.cmd("kill @e[type=skeleton]")
    first = hurts[0] if hurts else {}
    row.said = json.dumps(hurts)[:300]
    row.world = f"{len(hurts)} combat packet(s)"
    row.ok = (len(hurts) == 1 and first.get("source") == "mob"
              and (first.get("by") or {}).get("type_id") == "minecraft:skeleton"
              and (first.get("cause") or {}).get("id") == "minecraft:arrow")


# --- mining what does not stay air ---------------------------------------------------

@scenario("M-water", "mine", "mine_block stone that water flows into once it breaks",
          "SUCCESS in seconds, not 20 s of 'the server put it back'")
def m_water(c: Ctx, row: Row) -> None:
    c.w.set_block((2, FEET, 0), "stone")
    for cell in [(4, FEET, 0), (3, FEET, 1), (3, FEET, -1), (3, FEET + 1, 0)]:
        c.w.set_block(cell, "glass")
    c.w.set_block((3, FEET, 0), "water")
    c.w.give("stone_pickaxe", 1)
    c.fresh()
    p, row.seconds = c.run("mine_block", timeout=70.0, x=2, y=FEET, z=0)
    gone = not c.w.is_block((2, FEET, 0), "stone")
    row.said, row.world = text_of(p), f"stone_gone={gone}"
    row.ok = gone and succeeded(p) and row.seconds < 10


@scenario("M-sand", "mine", "mine_block the bottom of a 3-high sand column",
          "SUCCESS: the sand falling into its place is not the server putting it back")
def m_sand(c: Ctx, row: Row) -> None:
    c.w.fill((2, FEET, 0), (2, FEET + 2, 0), "sand")
    c.fresh()
    p, row.seconds = c.run("mine_block", timeout=70.0, x=2, y=FEET, z=0)
    left = sum(c.w.is_block((2, y, 0), "sand") for y in range(FEET, FEET + 3))
    row.said, row.world = text_of(p), f"sand_left={left}/3"
    row.ok = succeeded(p) and left == 2 and row.seconds < 10


def _left_but_carried(p: Packet | None, carried: dict[str, int]) -> bool:
    """The answer says a drop was left behind while the server says she carries it."""
    lines = (p or {}).get("log") or []
    return any(f"left {item} " in line for line in lines for item, n in carried.items() if n > 0)


def _shell(c: Ctx, center: Cell, block: str) -> list[Cell]:
    """A 3x3x3 of `block` with the centre left for the target: every cell of it."""
    x, y, z = center
    c.w.fill((x - 1, y - 1, z - 1), (x + 1, y + 1, z + 1), block)
    return [(x + dx, y + dy, z + dz) for dx in (-1, 0, 1) for dy in (-1, 0, 1) for dz in (-1, 0, 1)
            if (dx, dy, dz) != (0, 0, 0)]


@scenario("L-leaves", "mine", "mine_block a log sealed in leaves on every side, 3 blocks away",
          "SUCCESS only after breaking leaves (no line reaches the log without); she digs in for the drop")
def l_leaves(c: Ctx, row: Row) -> None:
    log = (3, FEET + 1, 0)
    shell = _shell(c, log, "oak_leaves[persistent=true]")
    c.w.set_block(log, "oak_log")
    c.fresh()
    p, row.seconds = c.run("mine_block", timeout=70.0, x=log[0], y=log[1], z=log[2])
    gone = c.w.is_block(log, "air")
    broken = len(shell) - c.w.placed(shell, "oak_leaves")
    got = c.w.count("oak_log")
    row.said, row.world = text_of(p), f"log_gone={gone} carried={got} leaves_broken={broken}/{len(shell)}"
    row.ok = succeeded(p) and gone and got >= 1 and broken >= 1 and not _left_but_carried(p, {"oak_log": got})


@scenario("L-tree", "mine", "mine_block the base of a 4-log trunk whose top two logs sit in a leaf canopy",
          "SUCCESS: all 4 logs mined and carried, the canopy only opened where it was in the way")
def l_tree(c: Ctx, row: Row) -> None:
    trunk = [(4, y, 0) for y in range(FEET, FEET + 4)]
    c.w.fill((3, FEET + 2, -1), (5, FEET + 4, 1), "oak_leaves[persistent=false]")
    for cell in trunk:
        c.w.set_block(cell, "oak_log")
    c.fresh()
    p, row.seconds = c.run("mine_block", timeout=70.0, x=4, y=FEET, z=0)
    time.sleep(1.5)
    left = c.w.placed(trunk, "oak_log")
    got = c.w.count("oak_log")
    canopy = [(x, y, z) for x in (3, 4, 5) for y in range(FEET + 2, FEET + 5) for z in (-1, 0, 1)
              if (x, z) != (4, 0) or y == FEET + 4]
    broken = len(canopy) - c.w.placed(canopy, "oak_leaves")
    row.said, row.world = text_of(p), f"logs_left={left} carried={got} leaves_broken={broken}/{len(canopy)}"
    row.ok = succeeded(p) and left == 0 and got == len(trunk)


@scenario("L-buried", "mine", "mine_block iron ore one under the grass 3 blocks away, stone pickaxe carried",
          "SUCCESS only after digging: grass on top and dirt on every side cover every line to it")
def l_buried(c: Ctx, row: Row) -> None:
    ore = (3, GROUND - 1, 0)
    c.w.set_block(ore, "iron_ore")
    cover = [(x, y, z) for x in (2, 3, 4) for y in (GROUND - 1, GROUND) for z in (-1, 0, 1) if (x, y, z) != ore]
    c.w.give("stone_pickaxe")
    c.fresh()
    try:
        p, row.seconds = c.run("mine_block", timeout=70.0, x=ore[0], y=ore[1], z=ore[2])
        time.sleep(1.0)
        gone = c.w.is_block(ore, "air")
        dug = sum(1 for cell in cover if c.w.is_block(cell, "air"))
        got = c.w.count("raw_iron")
        row.said, row.world = text_of(p), f"ore_gone={gone} raw_iron={got} dug={dug}/{len(cover)}"
        row.ok = succeeded(p) and gone and dug >= 1 and got >= 1 and not _left_but_carried(p, {"raw_iron": got})
    finally:
        # she ends up down the hole: refilling it over her would bury her
        c.w.cmd(f"tp {c.w.player} 0.5 {FEET} 0.5")
        c.w.restore_ground((1, 0, -2), (5, 0, 2))


@scenario("L-chest", "mine", "mine_block a log with two stacked chests between her and it",
          "SUCCESS from another side; both chests still there")
def l_chest(c: Ctx, row: Row) -> None:
    log = (3, FEET, 0)
    chests = [(2, FEET, 0), (2, FEET + 1, 0)]
    for cell in chests:
        c.w.set_block(cell, "chest")
    c.w.set_block(log, "oak_log")
    c.fresh()
    p, row.seconds = c.run("mine_block", timeout=70.0, x=log[0], y=log[1], z=log[2])
    gone = c.w.is_block(log, "air")
    kept = c.w.placed(chests, "chest")
    row.said, row.world = text_of(p), f"log_gone={gone} chests={kept}/2"
    row.ok = succeeded(p) and gone and kept == 2


# --- finding what does not come --------------------------------------------------------

@scenario("F-leaves", "find", "find_block oak_leaves count=3, no shears",
          "FAILURE_NO_DROPS after a few leaves, not three minutes of clearing the canopy")
def f_leaves(c: Ctx, row: Row) -> None:
    c.w.fill((3, FEET, -2), (6, FEET + 2, 2), "oak_leaves[persistent=true]")
    c.fresh()
    p, row.seconds = c.run("find_block", timeout=240.0, block="oak_leaves", count=3)
    row.said, row.world = text_of(p), f"leaves_carried={c.w.count('oak_leaves')}"
    row.ok = result_of(p) == "FAILURE_NO_DROPS" and row.seconds < 60


@scenario("F-grass", "find", "find_block grass_block count=2",
          "SUCCESS: grass drops dirt, and dirt is what counts")
def f_grass(c: Ctx, row: Row) -> None:
    c.fresh()
    p, row.seconds = c.run("find_block", timeout=240.0, block="grass_block", count=2)
    dirt = c.w.count("dirt")
    row.said, row.world = text_of(p), f"dirt={dirt}"
    row.ok = succeeded(p) and dirt >= 2


@scenario("F-full", "find", "find_block stone with every inventory slot full of sticks",
          "FAILURE_INVENTORY_FULL at once")
def f_full(c: Ctx, row: Row) -> None:
    for slot in range(36):
        c.w.cmd(f"item replace entity {c.w.player} container.{slot} with stick 64")
    c.w.give("stone", 1)
    c.w.set_block((2, FEET, 0), "stone")
    c.fresh()
    p, row.seconds = c.run("find_block", timeout=240.0, block="stone", count=1)
    row.said, row.world = text_of(p), f"stone_kept={c.w.is_block((2, FEET, 0), 'stone')}"
    row.ok = result_of(p) == "FAILURE_INVENTORY_FULL" and row.seconds < 5


# --- building round what is someone's, and above her reach ---------------------------------

@scenario("B-chest", "build", "build a 3x1x3 cobblestone floor with clear=true over a chest",
          "the chest stays (protected, and said so); the other 8 cells are built")
def b_chest(c: Ctx, row: Row) -> None:
    c.w.set_block((3, FEET, 3), "chest")
    c.w.give("cobblestone", 16)
    c.fresh()
    p, row.seconds = c.run("build", timeout=620.0, clear=True, origin={"x": 2, "y": FEET, "z": 2},
                           ops=[{"op": "fill", "from": [0, 0, 0], "to": [2, 0, 2], "block": "cobblestone"}])
    chest = c.w.is_block((3, FEET, 3), "chest")
    placed = c.w.placed([(x, FEET, z) for x in (2, 3, 4) for z in (2, 3, 4) if (x, z) != (3, 3)], "cobblestone")
    row.said, row.world = text_of(p), f"chest_kept={chest} placed {placed}/8"
    row.ok = chest and placed == 8 and "protected" in text_of(p)


TALL = [(x, y, 4) for y in range(FEET, FEET + 10) for x in range(-1, 2)]


@scenario("B-tall", "build", "build a 3-wide wall 10 high, cobblestone for it and dirt to stand on",
          "SUCCESS: the top rows from a pillar, dug back down afterwards")
def b_tall(c: Ctx, row: Row) -> None:
    c.w.give("cobblestone", 30)
    c.w.give("dirt", 32)
    c.fresh()
    p, row.seconds = c.run("build", timeout=620.0, origin={"x": -1, "y": FEET, "z": 4},
                           ops=[{"op": "fill", "from": [0, 0, 0], "to": [2, 9, 0], "block": "cobblestone"}])
    placed = c.w.placed(TALL, "cobblestone")
    # from her feet up: the grass under the wall turns to dirt on its own
    pillars = len(c.w.find("dirt", (0, FEET + 5, 4), r=3, dy=5))
    row.said, row.world = text_of(p), f"placed {placed}/30, dirt left standing {pillars}"
    row.ok = placed == 30 and pillars == 0 and succeeded(p)


@scenario("H-lock", "build", "build 5 oak_stairs facing east while look_at asks her to look west, over and over",
          "every stair faces east: a glance waits for the click")
def h_lock(c: Ctx, row: Row) -> None:
    c.w.give("oak_stairs", 8)
    c.fresh()
    t0 = c.mod.send("build", origin={"x": -2, "y": FEET, "z": 3}, palette={"S": "oak_stairs[facing=east]"},
                    layers=[["SSSSS"]])
    rid = c.mod.last_id
    looks = 0
    done = None
    while done is None and time.time() - t0 < 120:
        c.mod.send("look_at", x=-30, y=FEET + 1, z=3)
        looks += 1
        time.sleep(0.3)
        done = c.mod.wait_for(t0, lambda q: q.get("id") == rid and q.get("status") == "FINISHED", 0.01)
    row.seconds = time.time() - t0
    east = sum(c.w.is_block((x, FEET, 3), "oak_stairs[facing=east]") for x in range(-2, 3))
    row.said, row.world = text_of(done), f"facing east {east}/5 with {looks} look_at sent"
    row.ok = east == 5 and succeeded(done)


# --- reflexes that own the body ---------------------------------------------------------

@scenario("G-clutch", "reflex", "falling 12 blocks with a water bucket in the hotbar, a move_to sent mid-fall",
          "the move_to is refused while she lands; no damage; the water taken back into the bucket")
def g_clutch(c: Ctx, row: Row) -> None:
    c.w.cmd(f"item replace entity {c.w.player} hotbar.3 with water_bucket")
    c.fresh()
    health = c.fresh()["player"]["health"]
    t0 = time.time()
    c.w.cmd(f"tp {c.w.player} 0.5 {FEET + 12} 0.5")
    started = c.mod.wait_for(t0, lambda q: q.get("type") == "reflex" and q.get("reflex") == "clutch", 10.0)
    busy, _ = c.run("move_to", timeout=10.0, x=5, y=FEET, z=0)
    ended = c.mod.wait_for(t0, lambda q: q.get("type") == "reflex" and q.get("reflex") == "clutch"
                           and q.get("event") == "finished", 20.0)
    row.seconds = time.time() - t0
    time.sleep(1.0)
    after = c.fresh()["player"]["health"]
    buckets = c.w.count("water_bucket")
    water = len(c.w.find("water", (0, FEET, 0), r=2, dy=1))
    row.said = f"{text_of(busy)} | {(ended or {}).get('message', '(no clutch ended)')}"
    row.world = f"health {health}->{after} water_bucket={buckets} water_left={water}"
    row.ok = (started is not None and result_of(busy) == "FAILURE_BUSY" and ended is not None
              and after >= health and buckets == 1 and water == 0)


@scenario("D-dead", "reflex", "a move_to sent the moment she dies",
          "FAILURE_DEAD, and the respawn reflex after")
def d_dead(c: Ctx, row: Row) -> None:
    c.fresh()
    t0 = time.time()
    c.w.cmd(f"kill {c.w.player}")
    time.sleep(0.2)
    p, row.seconds = c.run("move_to", timeout=10.0, x=5, y=FEET, z=0)
    back = c.mod.wait_for(t0, lambda q: q.get("type") == "reflex" and q.get("reflex") == "respawn"
                          and q.get("event") == "finished", 20.0)
    row.said, row.world = text_of(p), (back or {}).get("message", "(never respawned)")
    row.ok = result_of(p) == "FAILURE_DEAD" and back is not None


# --- runner ------------------------------------------------------------------

def select(only: str) -> list[Scenario]:
    if not only:
        return list(SCENARIOS)
    wanted = {w.strip().lower() for w in only.split(",") if w.strip()}
    return [s for s in SCENARIOS if s.group in wanted or s.sid.lower() in wanted]


def print_table(rows: list[Row]) -> None:
    head = ("id", "said", "world", "s", "")
    lines = [head] + [(r.sid, _clip(r.said, 70), _clip(r.world, 44), f"{r.seconds:.1f}", verdict(r))
                      for r in rows]
    widths = [max(len(line[i]) for line in lines) for i in range(len(head))]
    for line in lines:
        print("  ".join(cell.ljust(w) for cell, w in zip(line, widths)))
    tried = [r for r in rows if not r.skipped]
    passed = sum(r.ok for r in tried)
    skipped = len(rows) - len(tried)
    print(f"\n{passed}/{len(tried)} passed" + (f", {skipped} skipped" if skipped else ""))


def verdict(row: Row) -> str:
    return "SKIP" if row.skipped else "PASS" if row.ok else "FAIL"


def _clip(text: str, n: int) -> str:
    text = " ".join(str(text).split())
    return text if len(text) <= n else text[: n - 1] + "…"


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--only", default="", help="comma-separated groups or scenario ids")
    ap.add_argument("--list", action="store_true", help="list the scenarios and exit")
    ap.add_argument("--unfocus", action="store_true", help="take the focus away from the game for E-focus")
    ap.add_argument("--log", type=Path, default=DEFAULT_LOG, help="where every packet is recorded (jsonl)")
    args = ap.parse_args()

    chosen = select(args.only)
    if args.list:
        for s in chosen:
            print(f"{s.sid:9} {s.group:9} {s.what}  ->  {s.expect}")
        return
    if not chosen:
        sys.exit(f"nothing matches --only {args.only}")

    args.log.parent.mkdir(parents=True, exist_ok=True)
    mod = Mod(log_path=str(args.log))
    ctx = Ctx(mod, World(Rcon()), args.unfocus)
    hs = mod.handshake or {}
    print(f"beacraft {hs.get('mod_version')} on {hs.get('mc_version')}, protocol {mod.protocol}\n")

    rows: list[Row] = []
    for s in chosen:
        row = Row(s.sid, s.group, s.what, s.expect)
        ctx.w.reset()
        time.sleep(1.0)
        try:
            s.fn(ctx, row)
        except Exception as e:  # noqa: BLE001 - a scenario that crashes is a failed row, not a dead run
            row.said, row.ok = f"harness error: {type(e).__name__}: {e}", False
        ctx.settle()
        rows.append(row)
        print(f"{row.sid:9} {verdict(row)}  {_clip(row.said, 90)}", flush=True)
        with open(args.log, "a", encoding="utf-8") as fh:
            fh.write(json.dumps({"row": asdict(row)}) + "\n")

    print()
    print_table(rows)
    mod.close()


if __name__ == "__main__":
    main()
