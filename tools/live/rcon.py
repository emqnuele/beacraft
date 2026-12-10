"""Minimal Source RCON client for the local test server.

    uv run tools/live/rcon.py "time set day" "list"
"""

from __future__ import annotations

import os
import socket
import struct
import sys

HOST = "127.0.0.1"
# moved with BEACRAFT_TEST_RCON: another server on this machine must never get our commands
PORT = int(os.environ.get("BEACRAFT_TEST_RCON", "25575"))
PASSWORD = "beatest"

_AUTH = 3
_COMMAND = 2


class Rcon:
    def __init__(self, host: str = HOST, port: int = PORT, password: str = PASSWORD,
                 timeout: float = 10.0):
        self.sock = socket.create_connection((host, port), timeout=timeout)
        self._id = 0
        self._send(_AUTH, password)
        request_id, _ = self._recv()
        if request_id == -1:
            raise PermissionError("rcon refused the password")

    def cmd(self, command: str) -> str:
        self._send(_COMMAND, command)
        return self._recv()[1]

    def close(self) -> None:
        self.sock.close()

    def _send(self, kind: int, body: str) -> None:
        self._id += 1
        data = struct.pack("<ii", self._id, kind) + body.encode("utf-8") + b"\x00\x00"
        self.sock.sendall(struct.pack("<i", len(data)) + data)

    def _recv(self) -> tuple[int, str]:
        size = struct.unpack("<i", self._read(4))[0]
        data = self._read(size)
        request_id = struct.unpack("<i", data[:4])[0]
        return request_id, data[8:-2].decode("utf-8", "replace")

    def _read(self, n: int) -> bytes:
        buf = b""
        while len(buf) < n:
            chunk = self.sock.recv(n - len(buf))
            if not chunk:
                raise ConnectionError("rcon closed")
            buf += chunk
        return buf


if __name__ == "__main__":
    r = Rcon()
    for c in sys.argv[1:]:
        print(f"> {c}\n{r.cmd(c)}")
