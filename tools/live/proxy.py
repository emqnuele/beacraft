# /// script
# requires-python = ">=3.10"
# dependencies = []
# ///
"""A TCP proxy that puts ping between the test client and the test server.

    uv run tools/live/proxy.py --delay 200     # each way, so 400 ms round trip
    uv run tools/live/client.py --server 127.0.0.1:25566

On localhost the server answers within a tick, so a client that reads its own
prediction instead of the server's answer looks right every time. With ping,
a block the server refuses is still on the client's screen when a hasty check
runs. Every byte is delayed by the same amount and nothing is reordered.
"""

from __future__ import annotations

import argparse
import asyncio
import time


async def pipe(reader: asyncio.StreamReader, writer: asyncio.StreamWriter, delay: float) -> None:
    queue: asyncio.Queue[tuple[float, bytes]] = asyncio.Queue()

    async def later() -> None:
        while True:
            due, data = await queue.get()
            if not data:
                break
            wait = due - time.monotonic()
            if wait > 0:
                await asyncio.sleep(wait)
            writer.write(data)
            await writer.drain()
        writer.close()

    sender = asyncio.create_task(later())
    try:
        while data := await reader.read(65536):
            queue.put_nowait((time.monotonic() + delay, data))
    except ConnectionError:
        pass
    queue.put_nowait((time.monotonic() + delay, b""))
    await sender


async def serve(listen: int, host: str, port: int, delay: float) -> None:
    async def handle(client_r: asyncio.StreamReader, client_w: asyncio.StreamWriter) -> None:
        server_r, server_w = await asyncio.open_connection(host, port)
        print(f">> client connected, {delay * 1000:.0f} ms each way", flush=True)
        await asyncio.gather(pipe(client_r, server_w, delay), pipe(server_r, client_w, delay),
                             return_exceptions=True)
        print(">> client gone", flush=True)

    srv = await asyncio.start_server(handle, "127.0.0.1", listen)
    print(f">> proxy on 127.0.0.1:{listen} -> {host}:{port}, {delay * 1000:.0f} ms each way", flush=True)
    async with srv:
        await srv.serve_forever()


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--delay", type=float, default=200.0, help="milliseconds each way")
    ap.add_argument("--listen", type=int, default=25566)
    ap.add_argument("--to", default="127.0.0.1:25565")
    args = ap.parse_args()
    host, port = args.to.rsplit(":", 1)
    try:
        asyncio.run(serve(args.listen, host, int(port), args.delay / 1000.0))
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
