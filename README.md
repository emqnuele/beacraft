# BeaCraft

Fabric client mod for Minecraft `1.21.1` that exposes a local WebSocket server
and executes AI-driven actions ("skills") in game — a WebSocket-driven agent
controller.

- **Author:** `emqnuele`
- **Version:** `1.0.0`
- **Minecraft:** `1.21.1` · **Loader:** Fabric · **Java:** `21`

## Quick start

This project ships a **portable, self-contained build environment** — it does
not require Java to be installed on your system. A local JDK is downloaded into
`./.jdk` on first build.

```bash
make setup     # download a portable JDK 21 into ./.jdk (only if missing)
make build     # compile + produce the remapped mod jar in build/libs/
make run       # launch Minecraft with the mod (Fabric client)
```

Run `make help` to see every available command.

| Command          | What it does                                            |
|------------------|---------------------------------------------------------|
| `make setup`     | Provision the portable JDK 21 (skipped if present)      |
| `make compile`   | Compile classes only                                    |
| `make test`      | Run the unit tests (pathfinding)                        |
| `make build`     | Full build + remapped publishable jar                   |
| `make jar`       | Print the path of the publishable jar                   |
| `make run`       | Launch the Fabric client with the mod loaded            |
| `make gensources`| Generate Minecraft sources for IDE navigation           |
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

The pathfinder talks to a `WorldOracle` rather than to `MinecraftClient`, so the
search is covered by unit tests that run without launching the game: `make test`.

## Runtime behavior

- The automation layer is enabled only when at least one WebSocket client is connected.
- If all clients disconnect, active automation is stopped and passive managers are disabled.

## License

[GNU AGPL v3.0](LICENSE) (AGPL-3.0-only), for every release after 3.2.0.
Releases up to 3.2.0 were published under MIT and keep it. [NOTICE](NOTICE)
has the copyright and the library the jar bundles.
