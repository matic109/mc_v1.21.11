"""Built by Olivia — https://discord.gg/TuYdwURgMH
Join passive flags to actual tick gaps, host counters and JFR stalls without assigning causation.
"""
import argparse
import csv
from datetime import datetime
import json
from pathlib import Path
import subprocess


def main(directory):
    root = Path(directory)
    destination = root / 'timing-review.json'
    if destination.exists():
        raise RuntimeError('Preserve existing timing review')
    analysis = json.loads((root / 'analysis.json').read_text())
    resources_file = root / 'resources.jsonl'
    resources = [json.loads(line) for line in resources_file.read_text().splitlines()] if resources_file.exists() else []
    windows = [json.loads(line) for line in (root / 'windows.jsonl').read_text().splitlines()]
    flight = {}
    for role in ('attacker', 'target'):
        recording = root / role / 'client.jfr'
        if not recording.exists():
            flight[role] = {'available': False}
            continue
        command = ['jfr', 'print', '--json', '--stack-depth', '6', '--events',
                   'jdk.ThreadPark,jdk.JavaMonitorEnter,jdk.FileRead,jdk.FileWrite,jdk.ThreadSleep,jdk.GarbageCollection,jdk.CPULoad',
                   str(recording)]
        result = subprocess.run(command, capture_output=True, text=True)
        if result.returncode:
            flight[role] = {'available': True, 'error': result.stderr}
            continue
        events = json.loads(result.stdout)['recording']['events']
        # Keep the saved recording intact; repeated CPU samples do not explain a blocking gap.
        events = [event for event in events if event['type'] == 'jdk.GarbageCollection'
                  or event['values'].get('eventThread', {}).get('javaName', '').startswith(('Render thread', 'Netty'))]
        flight[role] = {'available': True, 'events': events}
    gaps = {}
    for role in ('attacker', 'target'):
        ticks = root / role / 'ticks.tsv'
        gaps[role] = list(csv.DictReader(ticks.open(), delimiter='\t')) if ticks.exists() else []
    flags = analysis.get('ordinary_grim_flags', []) + analysis.get('ordinary_ncp_flags', [])
    contexts = []
    for flag in flags:
        stamp = int(flag['nanos'])
        anchor = min(windows, key=lambda item: abs(item['monotonic_ns'] - stamp))
        unix = (anchor['unix_ns'] + stamp - anchor['monotonic_ns']) / 1e9
        role_context = {}
        for role in ('attacker', 'target'):
            pauses = [row for row in gaps[role] if abs(int(row['nanos']) - stamp) <= 2_000_000_000
                      and float(row['gap_ms']) > 100]
            stalls = []
            for event in flight[role].get('events', []):
                values = event['values']
                start = datetime.fromisoformat(values['startTime'].replace('Z', '+00:00')).timestamp()
                if abs(start - unix) <= 2:
                    stalls.append(event)
            role_context[role] = {'tick_gaps_over_100ms': pauses, 'jfr_events_within_two_seconds': stalls}
        contexts.append({'flag': flag, 'estimated_unix_seconds': unix, 'roles': role_context,
                         'host_samples': [row for row in resources if abs(row['nanos'] - stamp) <= 2_000_000_000]})
    result = {'attribution': 'Built by Olivia — https://discord.gg/TuYdwURgMH',
              'limit': 'Correlated observations; no automatic claim of cause. Clock mapping uses the nearest paired window timestamp.',
              'available_memory_min_bytes': min((row['available_bytes'] for row in resources), default=None),
              'jfr_status': {role: {key: value for key, value in record.items() if key != 'events'} for role, record in flight.items()},
              'flag_contexts': contexts}
    destination.write_text(json.dumps(result, indent=2), encoding='utf8')
    print(json.dumps({'flags_reviewed': len(contexts), 'available_memory_min_bytes': result['available_memory_min_bytes'],
                      'jfr_status': result['jfr_status']}, indent=2))


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('directory')
    main(parser.parse_args().directory)
