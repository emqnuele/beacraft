# /// script
# requires-python = ">=3.10"
# dependencies = []
# ///
"""The BeaCraft client from source, joined straight to the local test server.

    uv run tools/live/client.py

Writes the options that keep a test client from pausing, beeping or asking
questions into run/options.txt, then runs `gradlew runClient` as player `Bea`.
"""

from __future__ import annotations

import os
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
OPTIONS = ROOT / "run" / "options.txt"
JAVA_HOME = ROOT / ".jdk" / "current"

# a client that pauses when it loses focus stops every skill mid-tick
SETTINGS = {
    "pauseOnLostFocus": "false",
    "soundCategory_master": "0.0",
    "renderDistance": "6",
    "simulationDistance": "6",
    "maxFps": "30",
    "onboardAccessibility": "false",
    "joinedFirstServer": "true",
    "tutorialStep": "none",
    "narrator": "0",
    "skipMultiplayerWarning": "true",
}


def write_options() -> None:
    lines = OPTIONS.read_text(encoding="utf-8").splitlines() if OPTIONS.exists() else []
    seen = set()
    out = []
    for line in lines:
        key = line.split(":", 1)[0]
        if key in SETTINGS:
            line = f"{key}:{SETTINGS[key]}"
            seen.add(key)
        out.append(line)
    out += [f"{k}:{v}" for k, v in SETTINGS.items() if k not in seen]
    OPTIONS.parent.mkdir(parents=True, exist_ok=True)
    OPTIONS.write_text("\n".join(out) + "\n", encoding="utf-8")


def main() -> None:
    if not (JAVA_HOME / "bin" / "java").exists():
        sys.exit("no portable JDK: run `make setup` first")
    write_options()
    env = dict(os.environ, JAVA_HOME=str(JAVA_HOME))
    args = "--quickPlayMultiplayer 127.0.0.1:25565 --username Bea --width 854 --height 480"
    sys.exit(subprocess.call(
        ["./gradlew", "runClient", "--console=plain", f"--args={args}"], cwd=ROOT, env=env))


if __name__ == "__main__":
    main()
