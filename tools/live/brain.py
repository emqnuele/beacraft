"""Scenarios seen through projectBEA's own MinecraftClient: what the body model reads.

Runs inside a projectBEA checkout so its client is the one under test:

    make live-brain BEA=../projectBEA
    # = cd ../projectBEA && uv run python <beacraft>/tools/live/brain.py
"""

from __future__ import annotations

import asyncio
import os
import sys
import time

sys.path.insert(0, os.getcwd())

from rcon import Rcon
from world import FEET, World

try:
    from src.core.skills.minecraft.client import MinecraftClient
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


async def main() -> None:
    w = World(Rcon())
    c = MinecraftClient("ws://127.0.0.1:8080", asyncio.get_running_loop())
    c.connect()
    await asyncio.wait_for(c.wait_until_ready(), 20)
    ok_all = True
    for name, fn in (("R-A", r_a), ("R-B", r_b)):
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
