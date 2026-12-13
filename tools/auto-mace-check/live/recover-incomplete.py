"""Built by Olivia — https://discord.gg/TuYdwURgMH
Retain an interrupted orchestration report; never infer completed combat.
"""
import datetime
import hashlib
import json
import pathlib
import shutil
import sys

REPO = pathlib.Path(__file__).resolve().parents[3]
ROOT = REPO / 'build/auto-mace-live'
run = ROOT / 'reports' / sys.argv[1]
if (run / 'summary.json').exists():
    raise RuntimeError('An existing summary must not be replaced')
identity = json.loads((ROOT / 'candidate-20261211-01-identity.json').read_text(encoding='utf-8-sig'))
for name in ['logs', 'plugins', 'server.properties', 'permissions.yml', 'ops.json', 'bukkit.yml', 'spigot.yml', 'config']:
    source, target = ROOT / 'grim' / name, run / 'server' / name
    if source.is_dir():
        shutil.copytree(source, target, ignore=shutil.ignore_patterns('*.jar', '*.gz', '*.db', '*.db-*', '*.mv.db', 'spark', 'bStats'), dirs_exist_ok=True)
    elif source.exists():
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(source, target)
summary = {'anticheat': 'grim', 'exe': identity['path'], 'exe_sha256': identity['sha256'],
           'complete': False, 'trials': [], 'baseline_type': 'scripted vanilla input; not a human manual baseline',
           'blocker': 'Two-client connection timeout. Server observer also failed to load an optional NCP class on Grim. No combat completed.',
           'recovered_after_orchestration_interruption': True,
           'recovery_recorded_utc': datetime.datetime.now(datetime.timezone.utc).isoformat(),
           'observation_files': [],
           'exe_unchanged': hashlib.sha256(pathlib.Path(identity['path']).read_bytes()).hexdigest() == identity['sha256']}
(run / 'summary.json').write_text(json.dumps(summary, indent=2))
print(run / 'summary.json')
