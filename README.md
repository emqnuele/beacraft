# BeaCraft

Forge client mod for Minecraft `26.2` that exposes a local WebSocket server
and executes AI-driven actions ("skills") in game — a WebSocket-driven agent
controller.

It is the Minecraft side of [ProjectBEA](https://github.com/emqnuele/projectBEA):
the brain lives there, and [its Minecraft docs](https://projectbea.emqnuele.dev/docs/skills/minecraft)
explain how the two talk. Jars are on [Modrinth](https://modrinth.com/project/projectbea).

One branch per loader and game version: `main` (Fabric 26.2), `forge/26.2`,
`neoforge/26.2` and `neoforge/1.21.1`. `mc/26.1` and `mc/1.21.1` are older
Fabric lines that no longer get updates.

- **Author:** `emqnuele`
- **Version:** `3.2.1`
- **Minecraft:** `26.2` · **Loader:** Forge `65.1.4` · **Java:** `25`

## Quick start

This project ships a **portable, self-contained build environment** — it does
not require Java to be installed on your system. A local JDK is downloaded into
`./.jdk` on first build.

```bash
make setup     # download a portable JDK 21 into ./.jdk (only if missing)
make build     # compile + produce the mod jar in build/libs/
make run       # launch Minecraft with the mod (Forge client)
```

Run `make help` to see every available command.

| Command          | What it does                                            |
|------------------|---------------------------------------------------------|
| `make setup`     | Provision the portable JDK 21 (skipped if present)      |
| `make compile`   | Compile classes only                                    |
| `make test`      | Run the unit tests (pathfinding)                        |
| `make baritone-api` | Rebuild the Baritone API jar in `libs/` (compile only) |
| `make build`     | Full build + publishable jar                            |
| `make jar`       | Print the path of the publishable jar                   |
| `make run`       | Launch the Forge client with the mod loaded            |
| `make clean`     | Remove build artifacts                                  |
| `make clean-all` | `clean` + remove the local JDK                          |
| `make env`       | Show the active Java environment                        |

The output mod jar is in `build/libs/` (the one **without** the `-sources` or
`-dev` suffix is the distributable mod).

## Architecture

- `BeaCraftMod` — entrypoint; starts the WebSocket server and registers managers.
- `SimpleWebSocketServer` — local WebSocket transport for the external agent.
- `skills/` — discrete actions the agent can invoke (mine, move, craft, attack…).
- `*Manager` — passive/background systems (auto-eat, self-preservation, anti-stuck…).
- `utils/` — pathfinding, rotation math, inventory tracking, screenshots.

The pathfinder talks to a `WorldOracle` rather than to `Minecraft`, so the search
is covered by unit tests that run without launching the game: `make test`.

## Development: live tests

Unit tests cover what runs without the game. What the mod does to a real world
is checked live, against a vanilla server, with three commands in three
terminals:

```bash
make live-server   # vanilla server for this branch's Minecraft version, flat world, RCON on 25575
make live-client   # the client from source, joined to it as `Bea`
make live-test     # the scenarios; ARGS="--only place,mine" or ARGS="--list"
```

`live-server` downloads the server jar named by Mojang's version manifest for
`minecraft_version` in `gradle.properties`, checks its sha1, and runs it with
the portable JDK in `run-server/` (`ARGS=--fresh` starts a new world). The
world is superflat with no mobs, no weather and a fixed noon.

Each scenario resets the area around the origin over RCON, sends real actions
over the websocket like the agent does, and then asks the **server** what
happened: which blocks are where, what the player carries, what lies on the
ground. A row passes when the action did what it is for and the mod said so
truthfully. Every packet is recorded to `run-server/scenarios.jsonl`.

The world spawn sits at `(0, -57, 200)` with 4 blocks of spawn protection and an
op who never joins (vanilla protects the spawn only when someone is op): the
`protect` scenarios move the spawn onto their own cells so that the server
refuses Bea, as it would refuse any player on a claimed or protected spot.
Vanilla only checks the protection when a dig starts, and finishes a dig of the
cell dug last without looking, so those scenarios dig cells no other scenario
digs.

With ping, a client that reads its own guess of a block instead of the server's
answer looks right on localhost and wrong on a real server. `make live-proxy`
(`ARGS="--delay 200"`, milliseconds each way) runs a TCP proxy on 25566, and
`make live-client ARGS="--server 127.0.0.1:25566"` joins through it.

A scenario that cannot be tried on this machine (E-focus while the game window
has the focus) is reported as `SKIP` and counted apart.

`make live-brain BEA=../projectBEA` runs the scenarios that need projectBEA's
own client and tools, from that checkout, so they show exactly what the body
model reads: answers under reflexes, a template house through
`build_template`, a tower through `build_script` (`ARGS="--only R-house"`).

The live tests need a window and a GPU, so they are not part of CI.

## Baritone (optional)

BeaCraft plans its own routes and needs nothing else. If the player installs
[Baritone](https://github.com/MeteorDevelopment/baritone) as a separate mod,
BeaCraft will use it — nothing of Baritone is bundled, and the mod builds and
runs exactly the same without it.

| `config/beacraft.json` → `baritoneMode` | What happens |
|---|---|
| `full` (default) | Baritone plans **and** walks. Parkour and its other movements are available. Its look-noise is off and `freeLook` is on, so Bea's head is still Bea's. |
| `plan` | Baritone plans, BeaCraft's own skills do the walking. Only moves those skills can perform are allowed, so no parkour. |
| `off` | BeaCraft's own A*, as if Baritone were not installed. |

Switch it in game with `/beacraft baritone off\|plan\|full`, and `/beacraft
baritone` on its own reports what is active. Baritone's path and goal lines are
off unless `baritoneDebugRender` is set.

Baritone is LGPL-3.0 and BeaCraft is AGPL-3.0. Since Baritone is never shipped here —
the player installs it, and `libs/baritone-api-*.jar` is compile-only — the two
stay comfortably apart. The jar is not committed: `make build` and the
other targets that compile build it on first use, and `make baritone-api`
rebuilds it.

## Install

Install [Forge](https://files.minecraftforge.net/) `65.1.4` or newer for Minecraft `26.2`
and drop the jar in the `mods` folder. The mod is client only. It widens a few
Minecraft members with an access transformer (`META-INF/accesstransformer.cfg`)
and nests its WebSocket library in the jar, so there is nothing else to install.

`make run` needs a JDK 8 on the machine (ForgeGradle starts the game through a
small Java 8 launcher). On Apple Silicon use an `aarch64` build such as Azul
Zulu 8 and let Gradle find it with `-Dorg.gradle.java.installations.paths=<jdk>`.

## Runtime behavior

- The automation layer is enabled only when at least one WebSocket client is connected.
- If all clients disconnect, active automation is stopped and passive managers are disabled.

## License

[GNU AGPL v3.0](LICENSE) (AGPL-3.0-only), for every release after 3.2.0.
Releases up to 3.2.0 were published under MIT and keep it. [NOTICE](NOTICE)
has the copyright and the library the jar bundles.
