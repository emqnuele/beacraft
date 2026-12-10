# /// script
# requires-python = ">=3.10"
# dependencies = []
# ///
"""The BeaCraft client from source, joined straight to the local test server.

    uv run tools/live/client.py
    uv run tools/live/client.py --baritone ~/Downloads/baritone-api-fabric-1.19.0.jar --mode plan
    uv run tools/live/client.py --server 127.0.0.1:25566     # through tools/live/proxy.py, with ping

Writes the options that keep a test client from pausing, beeping or asking
questions into run/options.txt, then runs `gradlew runClient` (the game arguments go in as -PliveArgs: see build.gradle) as player `Bea`.
With --baritone the Baritone mod jar goes into run/mods and --mode sets
`baritoneMode`; without it any Baritone jar is taken out of run/mods, so a run
says plainly which of the two it tests.
"""

from __future__ import annotations

import argparse
import json
import os
import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
OPTIONS = ROOT / "run" / "options.txt"
MODS = ROOT / "run" / "mods"
CONFIG = ROOT / "run" / "config" / "beacraft.json"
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


def set_baritone(jar: str | None, mode: str) -> None:
    MODS.mkdir(parents=True, exist_ok=True)
    for old in MODS.glob("baritone*.jar"):
        old.unlink()
    if jar:
        src = Path(jar).expanduser()
        if not src.is_file():
            sys.exit(f"no Baritone jar at {src}")
        shutil.copy2(src, MODS / src.name)
    config = json.loads(CONFIG.read_text(encoding="utf-8")) if CONFIG.exists() else {}
    config["baritoneMode"] = mode
    CONFIG.parent.mkdir(parents=True, exist_ok=True)
    CONFIG.write_text(json.dumps(config, indent=2) + "\n", encoding="utf-8")
    print(f"baritone: {'installed from ' + str(jar) if jar else 'not installed'}, mode {mode}")


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--baritone", help="the Baritone mod jar to run the client with")
    ap.add_argument("--mode", default="full", choices=["off", "plan", "full"], help="baritoneMode")
    ap.add_argument("--name", default="Bea", help="who joins: a second client plays somebody near her")
    ap.add_argument("--server", default=f"127.0.0.1:{os.environ.get('BEACRAFT_TEST_PORT', '25565')}",
                    help="where to join; 127.0.0.1:25566 goes through tools/live/proxy.py")
    opts = ap.parse_args()
    if not (JAVA_HOME / "bin" / "java").exists():
        sys.exit("no portable JDK: run `make setup` first")
    write_options()
    set_baritone(opts.baritone, opts.mode)
    env = dict(os.environ, JAVA_HOME=str(JAVA_HOME))
    args = f"--quickPlayMultiplayer {opts.server} --username {opts.name} --width 854 --height 480"
    sys.exit(subprocess.call(
        ["./gradlew", "runClient", "--console=plain", f"-PliveArgs={args}"], cwd=ROOT, env=env))


if __name__ == "__main__":
    main()
