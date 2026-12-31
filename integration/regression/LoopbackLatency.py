"""Optional three-player fixture. Only the test JVM's two local player links.

Run after ServerFixture has published boot-1 and before the clients start.
No inspection, recording, or modification of payloads. The host stays direct.
"""
import asyncio
import collections
import contextlib
import json
import random
import sys
from pathlib import Path

LOCAL = "127.0.0.1"
# Base one-way milliseconds, jitter, bytes/s per direction, pause every 13s.
PROFILES = {"guest": (75, 20, 2_000_000, 0), "third": (145, 45, 1_000_000, 600)}


async def pipe(reader, writer, profile, seed, stats, signals=None):
    delay, jitter, rate, stall = profile
    rng = random.Random(seed)
    clock = asyncio.get_running_loop().time
    queue = asyncio.Queue(64)

    async def receive():
        available = release = clock()
        pause = available + 13
        end_burst = None
        while data := await reader.read(16384):
            now = clock()
            available = max(now, available) + len(data) / rate
            due = available + (delay + rng.uniform(-jitter, jitter)) / 1000
            # A short stall on the ordered connection holds subsequent bytes too.
            # A test can hold only the third visitor's uplink across a rapid
            # shared transition. Cap the window even if the driver exits.
            if signals and end_burst is None and (signals / "delay-third-up").is_file():
                end_burst = now + 20
            if end_burst and now < end_burst and not (signals / "resume-third-up").is_file():
                # Optional delayed report past the old shared-notice window.
                # Only the test uplink is held. Never inspect or change packets.
                extra_ms = 2350 if (signals / "delay-notice-report").is_file() else 900
                due += extra_ms / 1000
                stats["extra_delay_ms"] = extra_ms
                stats["extra_delay_chunks"] += 1
            elif stall and now >= pause:
                pause = now + 13
                due += stall / 1000
                stats["stalls"] += 1
            release = max(due, release)
            await queue.put((release, now, data))
        await queue.put(None)

    async def deliver():
        while (item := await queue.get()) is not None:
            due, start, data = item
            if due > clock():
                await asyncio.sleep(due - clock())
            writer.write(data)
            await writer.drain()
            ms = round((clock() - start) * 1000)
            stats["bytes"] += len(data)
            stats["chunks"] += 1
            stats["sum_ms"] += ms
            stats["max_ms"] = max(stats["max_ms"], ms)

    async with asyncio.TaskGroup() as work:
        work.create_task(receive())
        work.create_task(deliver())


async def main(base):
    sig = base / "signals"
    meta = json.loads((base / "run.json").read_text(encoding="utf-8-sig"))
    pid, host, server = (sig / "boot-1").read_text().split()
    port = int(server)
    if not (pid.isdigit() and host == LOCAL and 1024 <= port <= 65535
            and int((sig / "port").read_text()) == port and base.name == meta["round"]
            and base.parent.name == "dedicated" and (base / "server/phase-1.log").is_file()
            and not (sig / "network-ready").exists()):
        raise RuntimeError("expected newly booted loopback regression world")
    stop = ("stop-1", "abort-1", "halt-1")
    report = {"test": base.name, "profiles": PROFILES, "server_pid": int(pid), "connections": []}
    counts = collections.Counter()
    busy = set()

    async def handle(role, client, outgoing):
        task = asyncio.current_task()
        busy.add(task)
        counts[role] += 1
        index = counts[role]
        record = {"role": role, "attempt": index, "up": collections.Counter(), "down": collections.Counter()}
        report["connections"].append(record)
        upstream = None
        try:
            if role == "third" and index == 1 and (sig / "retry-join-third").is_file():
                # Isolate a failure before login, without affecting a running room.
                await asyncio.sleep(.25)
                record["interrupted_before_level"] = True
                return
            remote, upstream = await asyncio.open_connection(LOCAL, port)
            seed = 109 * index + (3000 if role == "third" else 0)
            links = [
                asyncio.create_task(pipe(client, upstream, PROFILES[role], seed, record["up"],
                                         sig if role == "third" else None)),
                asyncio.create_task(pipe(remote, outgoing, PROFILES[role], seed+1, record["down"])),
            ]
            try:
                await asyncio.wait(links, return_when=asyncio.FIRST_COMPLETED)
            finally:
                for link in links:
                    link.cancel()
                errors = await asyncio.gather(*links, return_exceptions=True)
                for err in errors:
                    if isinstance(err, Exception):
                        record["close"] = type(err).__name__
        finally:
            for writer in (outgoing, upstream):
                if writer is not None:
                    writer.close()
                    with contextlib.suppress(OSError, TimeoutError):
                        await asyncio.wait_for(writer.wait_closed(), 2)
            busy.discard(task)

    def dump():
        tmp = base / "network.tmp"
        tmp.write_text(json.dumps(report, indent=2), encoding="utf-8")
        tmp.replace(base / "network.json")

    async with contextlib.AsyncExitStack() as servers:
        for role in PROFILES:
            server = await asyncio.start_server(lambda a, b, r=role: handle(r, a, b), LOCAL, 0)
            await servers.enter_async_context(server)
            (sig / ("port-" + role)).write_text(str(server.sockets[0].getsockname()[1]))
        (sig / "network-ready").write_text("ok")
        end = asyncio.get_running_loop().time() + (min(240, meta["minutes"]) + 4) * 60
        while not any((sig / s).exists() for s in stop) and asyncio.get_running_loop().time() < end:
            dump()
            await asyncio.sleep(1)
    for job in tuple(busy):
        job.cancel()
    await asyncio.gather(*busy, return_exceptions=True)
    dump()


if __name__ == "__main__":
    asyncio.run(main(Path(sys.argv[1]).resolve(strict=True)))
