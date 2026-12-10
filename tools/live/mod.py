"""Drives the BeaCraft mod over its websocket and records every packet.

It talks to the mod exactly like the brain does, so what it sees is what the
body model would see. Replies are matched by request id whenever the mod echoes
ids: matching by order reproduces the very bug the scenarios look for.
"""

from __future__ import annotations

import json
import os
import threading
import time
from collections.abc import Callable
from typing import Any

import websocket

URL = os.environ.get("BEACRAFT_TEST_MOD", "ws://127.0.0.1:8080")

Packet = dict[str, Any]


class Mod:
    def __init__(self, url: str = URL, log_path: str | None = None, wait: float = 15.0):
        self.packets: list[tuple[float, Packet]] = []  # every packet but the game state
        self.state: Packet = {}
        self.handshake: Packet | None = None
        self.last_id = ""
        self._n = 0
        self._lock = threading.Lock()
        self._log = open(log_path, "a", encoding="utf-8") if log_path else None  # noqa: SIM115
        self.ws = websocket.WebSocket()
        self.ws.connect(url, timeout=10)
        self.ws.settimeout(None)
        self._reader_thread = threading.Thread(target=self._reader, daemon=True)
        self._reader_thread.start()
        deadline = time.time() + wait
        while (not self.state or self.handshake is None) and time.time() < deadline:
            time.sleep(0.1)
        if not self.state:
            raise TimeoutError("the mod sent no game state: is a player in a world?")

    def close(self) -> None:
        try:
            self.ws.close()
        finally:
            if self._log:
                self._log.close()

    @property
    def protocol(self) -> int:
        return int((self.handshake or {}).get("protocol", 1))

    def _reader(self) -> None:
        while True:
            try:
                raw = self.ws.recv()
            except (websocket.WebSocketException, OSError):
                return
            try:
                data = json.loads(raw)
            except ValueError:
                continue
            now = time.time()
            with self._lock:
                if data.get("status") == "CONNECTED":
                    self.handshake = data
                if data.get("type") == "game_state":
                    self.state = data
                    continue
                self.packets.append((now, data))
            self._write({"t": now, "in": data})

    def _write(self, record: Packet) -> None:
        if self._log:
            self._log.write(json.dumps(record) + "\n")
            self._log.flush()

    def send(self, action: str, **params: Any) -> float:
        self._n += 1
        self.last_id = f"h{self._n}"
        payload = {"action": action, "parameters": params, "id": self.last_id}
        self._write({"t": time.time(), "out": payload})
        t0 = time.time()
        self.ws.send(json.dumps(payload))
        return t0

    def since(self, t0: float) -> list[Packet]:
        with self._lock:
            return [p for (t, p) in self.packets if t >= t0]

    def wait_for(self, t0: float, match: Callable[[Packet], bool],
                 timeout: float) -> Packet | None:
        deadline = time.time() + timeout
        while time.time() < deadline:
            for p in self.since(t0):
                if match(p):
                    return p
            time.sleep(0.05)
        return None

    def wait_finished(self, t0: float, timeout: float = 60.0,
                      rid: str | None = None) -> Packet | None:
        """The first answer after t0: for request `rid` when the mod echoes ids."""
        def answers(p: Packet) -> bool:
            if p.get("status") not in ("FINISHED", "IDLE", "INTERRUPTED"):
                return False
            return rid is None or self.protocol < 2 or p.get("id") == rid
        return self.wait_for(t0, answers, timeout)

    def run(self, action: str, timeout: float = 60.0, **params: Any) -> tuple[Packet | None, float]:
        t0 = self.send(action, **params)
        p = self.wait_finished(t0, timeout, rid=self.last_id)
        return p, time.time() - t0

    def inv(self) -> dict[str, int]:
        counts: dict[str, int] = {}
        inv = self.state.get("inventory") or {}
        for slot in (inv.get("hotbar") or []) + (inv.get("main") or []):
            name = str(slot.get("item", "")).split(":")[-1]
            if name and name != "air":
                counts[name] = counts.get(name, 0) + int(slot.get("count", 0))
        return counts

    def pos(self) -> tuple[float, float, float]:
        p = (self.state.get("player") or {}).get("position") or {}
        return (float(p.get("x", 0)), float(p.get("y", 0)), float(p.get("z", 0)))

    def fresh_state(self, wait: float = 1.3) -> Packet:
        """The mod sends a state packet every 20 ticks; wait for the next one."""
        ts = self.state.get("timestamp")
        deadline = time.time() + 5
        time.sleep(wait)
        while self.state.get("timestamp") == ts and time.time() < deadline:
            time.sleep(0.1)
        return self.state


def text_of(p: Packet | None) -> str:
    """`RESULT: message` as the brain renders it, from any packet generation."""
    if not p:
        return "(no answer)"
    message = p.get("message")
    details = p.get("details")
    if not message and isinstance(details, dict):
        message = details.get("message") or details.get("error")
    result = p.get("result") or p.get("status") or "?"
    return f"{result}: {message}" if message else str(result)
