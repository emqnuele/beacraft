# /// script
# requires-python = ">=3.10"
# dependencies = []
# ///
"""A vanilla Minecraft server for live tests, for the version this branch builds.

    uv run tools/live/server.py            # download if needed, then run in the foreground
    uv run tools/live/server.py --fresh    # throw the world away first

The jar comes from Mojang's version manifest for `minecraft_version` in
gradle.properties and is checked against the manifest's sha1. The world is a
superflat plains square with no mobs, no weather and a fixed noon, reachable
over RCON on 25575 (password `beatest`); BEACRAFT_TEST_PORT and BEACRAFT_TEST_RCON
move the two ports when something else has them. Everything lives in `run-server/`.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import shutil
import subprocess
import sys
import threading
import time
import urllib.request
import uuid
from pathlib import Path

from rcon import PORT as RCON_PORT
from rcon import Rcon
from world import SPAWN

ROOT = Path(__file__).resolve().parents[2]
SERVER_DIR = ROOT / "run-server"
JAVA = ROOT / ".jdk" / "current" / "bin" / "java"
GAME_PORT = int(os.environ.get("BEACRAFT_TEST_PORT", "25565"))
MANIFEST = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"

PROPERTIES = r"""online-mode=false
server-port=25565
server-ip=127.0.0.1
level-type=minecraft\:flat
spawn-protection=4
difficulty=easy
gamemode=survival
spawn-monsters=false
generate-structures=false
max-players=4
view-distance=8
simulation-distance=8
enforce-secure-profile=false
motd=bea-test
generator-settings={"layers"\:[{"block"\:"minecraft\:bedrock","height"\:1},{"block"\:"minecraft\:stone","height"\:3},{"block"\:"minecraft\:dirt","height"\:2},{"block"\:"minecraft\:grass_block","height"\:1}],"biome"\:"minecraft\:plains"}
enable-rcon=true
rcon.port=25575
rcon.password=beatest
"""

# vanilla only protects the spawn when someone is op (DedicatedServer.isUnderSpawnProtection):
# an op who never joins, so that Bea, who is not one, is refused like any player would be
OP = "Marco"

# 26.x renamed the gamerules and rejects the camelCase ones; before that only the camelCase ones exist
GAMERULES_26 = [
    "gamerule advance_time false",
    "gamerule spawn_mobs false",
    "gamerule spawn_monsters false",
    "gamerule advance_weather false",
    "gamerule keep_inventory true",
]
GAMERULES_OLD = [
    "gamerule doDaylightCycle false",
    "gamerule doMobSpawning false",
    "gamerule doWeatherCycle false",
    "gamerule keepInventory true",
]
SETUP = [
    "time set noon",
    "weather clear",
    # spawn protection is on (4 blocks) but away from where the scenarios play; a scenario
    # that wants the server to refuse her moves the spawn onto its own cells, then back
    f"setworldspawn {SPAWN[0]} {SPAWN[1]} {SPAWN[2]}",
]


def gamerules(version: str) -> list[str]:
    return GAMERULES_26 if int(version.split(".")[0]) >= 26 else GAMERULES_OLD


def minecraft_version() -> str:
    # gradle.properties is crlf: strip it or the version carries a \r
    for line in (ROOT / "gradle.properties").read_text(encoding="utf-8").splitlines():
        if line.startswith("minecraft_version="):
            return line.split("=", 1)[1].strip()
    sys.exit("minecraft_version is not in gradle.properties")


def _get(url: str) -> bytes:
    with urllib.request.urlopen(url, timeout=120) as resp:
        return resp.read()


def ensure_jar(version: str) -> Path:
    jar = SERVER_DIR / f"server-{version}.jar"
    if jar.exists():
        return jar
    versions = json.loads(_get(MANIFEST))["versions"]
    entry = next((v for v in versions if v["id"] == version), None)
    if entry is None:
        sys.exit(f"Mojang's manifest has no Minecraft {version}")
    server = json.loads(_get(entry["url"]))["downloads"]["server"]
    print(f">> downloading the {version} server ({server['size'] / 1e6:.1f} MB)")
    data = _get(server["url"])
    if hashlib.sha1(data).hexdigest() != server["sha1"]:
        sys.exit("the downloaded server jar does not match the manifest's sha1")
    SERVER_DIR.mkdir(parents=True, exist_ok=True)
    jar.write_bytes(data)
    return jar


def configure(fresh: bool) -> None:
    SERVER_DIR.mkdir(parents=True, exist_ok=True)
    if fresh:
        shutil.rmtree(SERVER_DIR / "world", ignore_errors=True)
    (SERVER_DIR / "eula.txt").write_text("eula=true\n", encoding="utf-8")
    properties = (PROPERTIES.replace("server-port=25565", f"server-port={GAME_PORT}")
                  .replace("rcon.port=25575", f"rcon.port={RCON_PORT}"))
    (SERVER_DIR / "server.properties").write_text(properties, encoding="utf-8")
    ops = [{"uuid": str(offline_uuid(OP)), "name": OP, "level": 4, "bypassesPlayerLimit": False}]
    (SERVER_DIR / "ops.json").write_text(json.dumps(ops, indent=2) + "\n", encoding="utf-8")


def offline_uuid(name: str) -> uuid.UUID:
    """The uuid an offline-mode server gives a name: java's UUID.nameUUIDFromBytes("OfflinePlayer:" + name)."""
    h = bytearray(hashlib.md5(f"OfflinePlayer:{name}".encode()).digest())
    h[6] = (h[6] & 0x0F) | 0x30
    h[8] = (h[8] & 0x3F) | 0x80
    return uuid.UUID(bytes=bytes(h))


def set_up_world() -> None:
    deadline = time.time() + 60
    while True:
        try:
            r = Rcon()
            break
        except OSError:
            if time.time() > deadline:
                print(">> rcon never came up: the world is not configured", flush=True)
                return
            time.sleep(1)
    for command in gamerules(minecraft_version()) + SETUP:
        r.cmd(command)
    r.close()
    print(f">> world configured: flat, no mobs, noon, spawn at {SPAWN}, rcon on {RCON_PORT}", flush=True)


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--fresh", action="store_true", help="delete the world before starting")
    args = ap.parse_args()

    if not JAVA.exists():
        sys.exit("no portable JDK: run `make setup` first")
    version = minecraft_version()
    jar = ensure_jar(version)
    configure(args.fresh)

    log = open(SERVER_DIR / "server.log", "a", encoding="utf-8")  # noqa: SIM115
    proc = subprocess.Popen(
        [str(JAVA), "-Xmx2G", "-jar", jar.name, "nogui"],
        cwd=SERVER_DIR, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT, text=True, bufsize=1,
    )
    print(f">> Minecraft {version} server starting in {SERVER_DIR}")
    assert proc.stdout is not None
    try:
        for line in proc.stdout:
            sys.stdout.write(line)
            sys.stdout.flush()
            log.write(line)
            log.flush()
            if "Done (" in line:
                threading.Thread(target=set_up_world, daemon=True).start()
    except KeyboardInterrupt:
        # stdin is /dev/null, so rcon is the only way to ask for a clean save
        try:
            r = Rcon()
            r.cmd("stop")
            r.close()
        except OSError:
            proc.terminate()
    finally:
        proc.wait(timeout=60)
        log.close()


if __name__ == "__main__":
    main()
