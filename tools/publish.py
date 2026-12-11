#!/usr/bin/env python3
"""Publish a BeaCraft build to Modrinth and to the BeaCraft GitHub releases.

    tools/publish.py --dry-run          # show exactly what would be sent
    tools/publish.py                    # modrinth + github
    tools/publish.py --modrinth-only
    tools/publish.py --github-only

Everything is derived from gradle.properties, so the game version on Modrinth
can never drift from the one the jar was compiled against again: the 1.0.0
listing claimed 1.21.1 through 1.21.11 and crashed on nine of them.

Needs MODRINTH_TOKEN in the environment (a Personal Access Token with
`write:version`, from https://modrinth.com/settings/pats) and an authenticated
`gh` for the GitHub half.
"""

from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
import urllib.error
import urllib.request
from pathlib import Path
from uuid import uuid4

ROOT = Path(__file__).resolve().parent.parent
MODRINTH_API = "https://api.modrinth.com/v2"
MODRINTH_SLUG = "projectbea"
# this branch builds for one loader: it must not collide with the fabric release of the same version
LOADER = "neoforge"
GITHUB_REPO = "emqnuele/beacraft"
USER_AGENT = "emqnuele/beacraft/publish (github.com/emqnuele/beacraft)"


# --- what we are publishing -------------------------------------------------

def load_dotenv() -> None:
    """Read .env into the environment. It holds MODRINTH_TOKEN and is gitignored."""
    path = ROOT / ".env"
    if not path.exists():
        return
    for line in path.read_text().splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        os.environ.setdefault(key.strip(), value.strip().strip('"').strip("'"))


def gradle_properties() -> dict:
    props = {}
    for line in (ROOT / "gradle.properties").read_text().splitlines():
        line = line.strip()
        if line and not line.startswith("#") and "=" in line:
            key, value = line.split("=", 1)
            props[key.strip()] = value.strip()
    return props


def changelog_for(version: str) -> str:
    # the loader's own notes first: a port has less to say than the release it ports
    path = ROOT / "changelogs" / f"{version}-{LOADER}.md"
    if not path.exists():
        path = ROOT / "changelogs" / f"{version}.md"
    if not path.exists():
        sys.exit(f"No changelog at {path.relative_to(ROOT)}. Write one before publishing.")
    return path.read_text().strip()


# --- modrinth ---------------------------------------------------------------

def modrinth_get(path: str, token: str | None = None):
    request = urllib.request.Request(f"{MODRINTH_API}{path}", headers=headers(token))
    with urllib.request.urlopen(request) as response:
        return json.load(response)


def headers(token: str | None = None) -> dict:
    head = {"User-Agent": USER_AGENT}
    if token:
        head["Authorization"] = token
    return head


def multipart(payload: dict, files: dict) -> tuple[str, bytes]:
    boundary = uuid4().hex
    body = bytearray()

    body += f'--{boundary}\r\n'.encode()
    body += b'Content-Disposition: form-data; name="data"\r\n'
    body += b'Content-Type: application/json\r\n\r\n'
    body += json.dumps(payload).encode() + b"\r\n"

    for name, path in files.items():
        body += f'--{boundary}\r\n'.encode()
        body += f'Content-Disposition: form-data; name="{name}"; filename="{path.name}"\r\n'.encode()
        body += b'Content-Type: application/java-archive\r\n\r\n'
        body += path.read_bytes() + b"\r\n"

    body += f'--{boundary}--\r\n'.encode()
    return boundary, bytes(body)


def publish_modrinth(version: str, game_version: str, jar: Path, changelog: str,
                     version_type: str, dry_run: bool) -> None:
    token = os.environ.get("MODRINTH_TOKEN")
    if not token and not dry_run:
        sys.exit("MODRINTH_TOKEN is not set.")

    project = modrinth_get(f"/project/{MODRINTH_SLUG}")
    number = f"{version}-{LOADER}"
    existing = {v["version_number"] for v in modrinth_get(f"/project/{MODRINTH_SLUG}/version")}
    if number in existing:
        sys.exit(f"Modrinth already has version {number}. Bump mod_version in gradle.properties.")

    payload = {
        "name": f"BeaCraft {version} ({LOADER})",
        "version_number": number,
        "changelog": changelog,
        "dependencies": [],
        "game_versions": [game_version],
        "version_type": version_type,
        "loaders": [LOADER],
        "featured": True,
        "project_id": project["id"],
        "file_parts": ["file"],
        "primary_file": "file",
    }

    if dry_run:
        print("POST /v2/version")
        print(json.dumps(payload, indent=2))
        print(f"  file: {jar.name} ({jar.stat().st_size} bytes)")
        return

    boundary, body = multipart(payload, {"file": jar})
    request = urllib.request.Request(
        f"{MODRINTH_API}/version", data=body, method="POST",
        headers={**headers(token), "Content-Type": f"multipart/form-data; boundary={boundary}"},
    )
    try:
        with urllib.request.urlopen(request) as response:
            created = json.load(response)
    except urllib.error.HTTPError as error:
        sys.exit(f"Modrinth refused the upload ({error.code}): {error.read().decode()}")

    print(f"Modrinth: https://modrinth.com/mod/{MODRINTH_SLUG}/version/{created['version_number']}")


def fix_legacy_game_versions(game_version: str, dry_run: bool) -> None:
    """Narrow every published version to the game version it was built for.

    1.0.0 went out claiming 1.21.1 to 1.21.11. It is compiled against 1.21.1
    and throws NoSuchMethodError on the rest, which is how it ended up in a
    1.21.11 mods folder crashing the game.
    """
    token = os.environ.get("MODRINTH_TOKEN")
    if not token and not dry_run:
        sys.exit("MODRINTH_TOKEN is not set.")

    for version in modrinth_get(f"/project/{MODRINTH_SLUG}/version"):
        if version["game_versions"] == [game_version]:
            continue
        print(f"{version['version_number']}: {version['game_versions']} -> [{game_version}]")
        if dry_run:
            continue
        request = urllib.request.Request(
            f"{MODRINTH_API}/version/{version['id']}",
            data=json.dumps({"game_versions": [game_version]}).encode(), method="PATCH",
            headers={**headers(token), "Content-Type": "application/json"},
        )
        try:
            urllib.request.urlopen(request)
        except urllib.error.HTTPError as error:
            sys.exit(f"Could not patch {version['version_number']} ({error.code}): {error.read().decode()}")


# --- github -----------------------------------------------------------------

def publish_github(version: str, assets: list[Path], changelog: str, dry_run: bool) -> None:
    tag = f"v{version}-{LOADER}"
    # the tag marks the commit the jar was built from, so that commit must be on github
    commit = subprocess.run(["git", "rev-parse", "HEAD"], cwd=ROOT, capture_output=True,
                            text=True, check=True).stdout.strip()
    pushed = subprocess.run(["git", "branch", "-r", "--contains", commit], cwd=ROOT,
                            capture_output=True, text=True, check=True).stdout.strip()
    if not pushed and not dry_run:
        sys.exit(f"{commit[:7]} is not on GitHub yet. Push the branch first.")
    existing = subprocess.run(["gh", "release", "view", tag, "-R", GITHUB_REPO],
                              capture_output=True, text=True)
    if existing.returncode == 0:
        sys.exit(f"GitHub already has release {tag}.")

    notes = ROOT / "build" / f"release-notes-{version}-{LOADER}.md"
    notes.parent.mkdir(parents=True, exist_ok=True)
    notes.write_text(changelog + "\n")

    command = [
        "gh", "release", "create", tag, "-R", GITHUB_REPO,
        "--title", f"BeaCraft v{version} ({LOADER})", "--notes-file", str(notes),
        "--target", commit,
        # latest is the fabric jar of the newest line
        "--latest=false",
        *[str(asset) for asset in assets],
    ]
    if dry_run:
        print(" ".join(command))
        return

    subprocess.run(command, check=True)
    print(f"GitHub: https://github.com/{GITHUB_REPO}/releases/tag/{tag}")
    print(f"Now point projectBEA's README.md and docs/skills/minecraft.md at "
          f"github.com/{GITHUB_REPO}/releases/tag/{tag.replace('+', '%2B')}: "
          f"the jar links are pinned by hand.")


# --- entry point ------------------------------------------------------------

def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--dry-run", action="store_true", help="print requests, send nothing")
    parser.add_argument("--modrinth-only", action="store_true")
    parser.add_argument("--github-only", action="store_true")
    parser.add_argument("--version-type", default="beta", choices=["release", "beta", "alpha"])
    parser.add_argument("--fix-legacy", action="store_true",
                        help="narrow older Modrinth versions to their real game version")
    args = parser.parse_args()

    load_dotenv()
    props = gradle_properties()
    version = props["mod_version"]
    game_version = props["minecraft_version"]

    jar = ROOT / "build" / "libs" / f"beacraft-{LOADER}-{version}.jar"
    sources = ROOT / "build" / "libs" / f"beacraft-{LOADER}-{version}-sources.jar"
    if not jar.exists():
        sys.exit(f"No {jar.relative_to(ROOT)}. Run: make build")

    changelog = changelog_for(version)
    print(f"BeaCraft {version} for Minecraft {game_version} ({version_label(args)})\n")

    if args.fix_legacy:
        fix_legacy_game_versions(game_version, args.dry_run)
        return

    if not args.github_only:
        publish_modrinth(version, game_version, jar, changelog, args.version_type, args.dry_run)
    if not args.modrinth_only:
        assets = [jar] + ([sources] if sources.exists() else [])
        publish_github(version, assets, changelog, args.dry_run)


def version_label(args) -> str:
    return "dry run" if args.dry_run else args.version_type


if __name__ == "__main__":
    main()
