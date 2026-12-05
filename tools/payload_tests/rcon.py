"""Tiny Source RCON client for the local Cash Clash test server."""
import re
import socket
import struct
import sys

PROPS = r"C:\Users\twins\Desktop\Network\cashclash-test\server.properties"


def _config():
    text = open(PROPS, encoding="utf-8").read()
    port = int(re.search(r"^rcon\.port=(\d+)", text, re.M).group(1))
    password = re.search(r"^rcon\.password=(.+)$", text, re.M).group(1).strip()
    return port, password


def _packet(req_id, kind, body):
    payload = struct.pack("<ii", req_id, kind) + body.encode("utf-8") + b"\x00\x00"
    return struct.pack("<i", len(payload)) + payload


def _read(sock):
    length = struct.unpack("<i", sock.recv(4))[0]
    data = b""
    while len(data) < length:
        data += sock.recv(length - len(data))
    req_id, kind = struct.unpack("<ii", data[:8])
    return req_id, data[8:-2].decode("utf-8", "replace")


def run(*commands):
    port, password = _config()
    out = []
    with socket.create_connection(("127.0.0.1", port), timeout=10) as sock:
        sock.sendall(_packet(1, 3, password))
        req_id, _ = _read(sock)
        if req_id == -1:
            raise RuntimeError("RCON auth failed")
        for i, command in enumerate(commands, start=2):
            sock.sendall(_packet(i, 2, command))
            out.append(_read(sock)[1])
    return out


if __name__ == "__main__":
    for line in run(*sys.argv[1:]):
        print(line)
