"""Built by Olivia — https://discord.gg/TuYdwURgMH
Ordered TCP relay. Deterministic byte-stream delays, never packet edits.
"""
import asyncio
import json
import os
import pathlib
import time


async def read_profile(path, log):
    # Windows can briefly deny a concurrent open while the driver replaces the
    # profile. Retry the same complete file; never silently use an old delay.
    for attempt in range(5):
        try:
            return json.loads(path.read_text()) if path.exists() else {}
        except PermissionError:
            log.write(json.dumps({'profile_read_retry': attempt + 1,
                                  'recorded_ns': time.perf_counter_ns()}) + '\n')
            log.flush()
            if attempt == 4:
                raise
            await asyncio.sleep(.001)


async def serve(root, port):
    profile = root / 'network.json'
    log = (root / 'network.jsonl').open('w', encoding='utf8')
    serial = 0

    async def accept(reader, writer):
        nonlocal serial
        serial += 1
        connection = serial
        upstream, outbound = await asyncio.open_connection('127.0.0.1', port)

        async def relay(source, target, direction):
            # Read independently of release timing; otherwise every sleep adds
            # another chunk's delay to bytes already waiting in the socket.
            queue = asyncio.Queue(maxsize=64)

            async def receive():
                count = 0
                previous_due = 0
                while data := await source.read(65536):
                    count += 1
                    received = time.perf_counter_ns()
                    settings = await read_profile(profile, log)
                    base = float(settings.get('one_way_ms', 0))
                    jitter = float(settings.get('jitter_ms', 0))
                    if not (0 <= base <= 500 and 0 <= jitter <= base):
                        raise ValueError('Invalid loopback delay profile')
                    delay = base + jitter * [-1, 0, 1, 0][count % 4]
                    due = max(previous_due, received + int(delay * 1e6))
                    previous_due = due
                    await queue.put((data, count, received, due, delay))
                await queue.put(None)

            async def release():
                while (chunk := await queue.get()) is not None:
                    data, count, received, due, delay = chunk
                    remaining = (due - time.perf_counter_ns()) / 1e9
                    if remaining > 0:
                        await asyncio.sleep(remaining)
                    target.write(data)
                    await target.drain()
                    log.write(json.dumps({'connection': connection, 'direction': direction, 'chunk': count,
                                          'bytes': len(data), 'received_ns': received, 'scheduled_ns': due,
                                          'released_ns': time.perf_counter_ns(), 'requested_ms': delay}) + '\n')
                    log.flush()

            receiving = asyncio.create_task(receive())
            releasing = asyncio.create_task(release())
            try:
                await asyncio.gather(receiving, releasing)
            finally:
                receiving.cancel()
                releasing.cancel()
                await asyncio.gather(receiving, releasing, return_exceptions=True)
                target.close()

        results = await asyncio.gather(relay(reader, outbound, 'c2s'), relay(upstream, writer, 's2c'), return_exceptions=True)
        for direction, result in zip(('c2s', 's2c'), results):
            if isinstance(result, BaseException):
                log.write(json.dumps({'connection': connection, 'direction': direction,
                                      'error': repr(result), 'recorded_ns': time.perf_counter_ns()}) + '\n')
                log.flush()

    server = await asyncio.start_server(accept, '127.0.0.1', 25639)
    (root / 'relay-ready.json').write_text(json.dumps({'pid': os.getpid(), 'bind': '127.0.0.1', 'port': 25639}))
    async with server:
        await server.serve_forever()


if __name__ == '__main__':
    import sys
    asyncio.run(serve(pathlib.Path(sys.argv[1]), int(sys.argv[2])))
