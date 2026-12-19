"""Read-only subscription; deliberately contains no MCU write/event encoder."""
import sys
import socket
import struct
import time


def exact(sock, size, deadline):
    result = bytearray()
    while len(result) < size:
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            raise TimeoutError('subscription deadline')
        sock.settimeout(remaining)
        chunk = sock.recv(size - len(result))
        if not chunk:
            raise EOFError('middleware disconnected')
        result.extend(chunk)
    return bytes(result)


def collect():
    widgets = sys.argv[1:] == ["widgets"]
    sent = -1
    started = time.monotonic()
    deadline = started + (200 if sys.argv[1:]==["trial"] else 38)
    last, counts = {}, [0, 0]
    with socket.socket(socket.AF_UNIX, socket.SOCK_STREAM) as sock:
        sock.settimeout(3)
        sock.connect('/tbox/oemdata/middleware.socket')
        # kind=1: subscribe. There is no kind=2 / service7 method5 send path.
        subscriptions = [struct.pack('<HIIHH', 12, 1, 800 + m, 7, m) for m in (0, 2)]
        for request in subscriptions:
            sock.sendall(request)
        while widgets or time.monotonic() < deadline:
            if widgets:
                if time.monotonic() - (started if sent < 0 else sent) > 5:
                    break
                deadline = time.monotonic() + 4
            try:
                size = struct.unpack('<H', exact(sock, 2, deadline))[0]
                if not 12 <= size <= 65534:
                    raise ValueError('IPC size')
                message = exact(sock, size, deadline)
            except (TimeoutError, socket.timeout):
                break
            kind, mid, service, method = struct.unpack_from('<IIHH', message)
            if kind == 7 and service == 7 and method in (0, 2):
                print("ack", method, flush=True)
            if kind != 2 or service != 7 or method not in (0, 2):
                continue
            data = message[12:]
            if len(data) < 5:
                raise ValueError('McuPacket size')
            route, ext, seq, length = struct.unpack_from('<BBBH', data)
            if len(data) != 5 + length:
                raise ValueError('McuPacket body size')
            if route not in (0x11, 0x13) or length < 2:
                continue
            can_id = int.from_bytes(data[5:7], 'big')
            # 0x387 is event-driven. Other route 17 traffic proves only link
            # liveness, never a change in washer state.
            if widgets and route == 17 and can_id != 0x387 and 2 < length <= 66:
                now = time.monotonic()
                if now - sent >= 0.2:
                    print("live", int((now-started)*1000), flush=True)
                    sent = now
            if can_id != 0x387 or length != 10:
                continue
            counts[int(route == 0x13)] += 1
            body = int.from_bytes(data[7:], 'little')
            if widgets:
                # A heartbeat must be backed by a real frame, never a timer alone.
                if route != 17:
                    continue
                now = time.monotonic()
                code = (body >> 24) & 7
                if code != last.get(route) or now - sent >= 0.2:
                    print("sample", int((now-started)*1000), code, flush=True)
                    sent, last[route] = now, code
                continue
            previous = last.get(route)
            if previous != body:
                delta = 0 if previous is None else previous ^ body
                print('edge', int((time.monotonic()-started)*1000), route,
                      (body >> 24) & 7, '%016x' % delta, flush=True)
                last[route] = body
    print('end', *counts, flush=True)


if __name__ == '__main__':
    collect()
