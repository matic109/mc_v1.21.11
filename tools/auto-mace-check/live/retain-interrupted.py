"""Built by Olivia — https://discord.gg/TuYdwURgMH
Retain raw evidence after external termination; never marks a run complete.
"""
import json
from pathlib import Path
import shutil
import sys
from datetime import datetime, timezone

REPO = Path(__file__).resolve().parents[3]
root = REPO / sys.argv[1]
summary = json.loads((root / "summary.json").read_text())
if summary.get("complete") or summary.get("finished_utc"):
    raise RuntimeError("The run already has a terminal receipt")
server = REPO / "build/auto-mace-live" / summary["anticheat"]
for name in ("logs", "plugins", "server.properties", "permissions.yml", "ops.json", "bukkit.yml", "spigot.yml", "config"):
    source, target = server / name, root / "server" / name
    if source.is_dir():
        shutil.copytree(source, target, ignore=shutil.ignore_patterns("*.jar", "*.gz", "spark", "bStats"), dirs_exist_ok=True)
    elif source.exists():
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(source, target)
started = datetime.fromisoformat(summary["started_utc"].replace("Z", "+00:00")).timestamp() * 1000
summary["observation_files"] = sorted(path.name for path in (server / "plugins/MaceObserver").glob("observations-*.tsv")
                                      if int(path.stem.split("-")[-1]) >= started)
summary["blocker"] = "External shell execution timeout terminated the runner before normal cleanup."
summary["finished_utc"] = datetime.now(timezone.utc).isoformat()
summary["complete"] = False
(root / "summary.json").write_text(json.dumps(summary, indent=2))
print(root)
