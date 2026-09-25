"""Setting up and checking the flat test world over RCON.

The world is superflat: bedrock at y=-64, stone -63..-61, dirt -60..-59, grass
at -58, so a player stands at y=-57. Every scenario starts from `reset`.
"""

from __future__ import annotations

import re
from collections.abc import Iterable

from rcon import Rcon

PLAYER = "Bea"
GROUND = -58
FEET = -57
HALF = 24
TOP = -30

Cell = tuple[int, int, int]


class World:
    def __init__(self, rcon: Rcon, player: str = PLAYER):
        self.r = rcon
        self.player = player

    def cmd(self, command: str) -> str:
        return self.r.cmd(command)

    def reset(self) -> None:
        """An empty flat square around the origin, and a fed, empty-handed Bea."""
        self.cmd("kill @e[type=!player]")
        # fill is capped at 32768 blocks per call, so clear in slabs
        for y in range(FEET, TOP + 1, 4):
            self.cmd(f"fill -{HALF} {y} -{HALF} {HALF} {min(y + 3, TOP)} {HALF} air")
        self.cmd(f"fill -{HALF} -60 -{HALF} {HALF} -59 {HALF} dirt")
        self.cmd(f"fill -{HALF} {GROUND} -{HALF} {HALF} {GROUND} {HALF} grass_block")
        self.cmd(f"tp {self.player} 0.5 {FEET} 0.5 0 0")
        self.cmd(f"clear {self.player}")
        self.cmd(f"effect clear {self.player}")
        self.cmd(f"effect give {self.player} instant_health 1 10 true")
        # a full stomach keeps the auto-eat reflex out of scenarios that are not about it
        self.cmd(f"effect give {self.player} saturation 2 20 true")
        self.cmd("kill @e[type=item]")

    def is_block(self, cell: Cell, block: str) -> bool:
        x, y, z = cell
        return "passed" in self.cmd(f"execute if block {x} {y} {z} {block}")

    def set_block(self, cell: Cell, block: str) -> None:
        x, y, z = cell
        self.cmd(f"setblock {x} {y} {z} {block}")

    def fill(self, a: Cell, b: Cell, block: str) -> None:
        self.cmd(f"fill {a[0]} {a[1]} {a[2]} {b[0]} {b[1]} {b[2]} {block}")

    def give(self, item: str, count: int = 1) -> None:
        self.cmd(f"give {self.player} {item} {count}")

    def count(self, item: str) -> int:
        """How many she carries, asked of the server rather than of the mod."""
        out = self.cmd(f"clear {self.player} {item} 0")
        m = re.search(r"(\d+)", out)
        return int(m.group(1)) if m and "No items" not in out else 0

    def items_on_ground(self) -> int:
        out = self.cmd("execute if entity @e[type=item]")
        m = re.search(r"count:\s*(\d+)", out, re.IGNORECASE)
        return int(m.group(1)) if m else 0

    def placed(self, cells: Iterable[Cell], block: str) -> int:
        return sum(1 for c in cells if self.is_block(c, block))
