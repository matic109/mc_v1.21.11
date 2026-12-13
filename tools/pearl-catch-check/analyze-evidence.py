"""Built by Olivia — https://discord.gg/TuYdwURgMH

Retain every flag with packet/timing context; never subtract setup or late flags.
"""
import argparse
import csv
import hashlib
import json
from pathlib import Path
import re
from collections import Counter
from datetime import datetime


def analyze(directory, observer=None):
    report = {"path": str(directory), "trials": {}, "all_flags": [], "coverage": {}}
    flag_pattern = re.compile(r"PearlCheck (?:failed|violated) ([^ ]+)")
    for file in sorted(directory.glob("*-packets.tsv")):
        name = file.name.removesuffix("-packets.tsv")
        with file.open(encoding="utf-8-sig", newline="") as stream:
            rows = list(csv.DictReader(stream, delimiter="\t"))
        ticks = [int(row["nanoseconds"]) for row in rows if row["packet"] == "TICK_END"]
        gaps = [(b - a) / 1e6 for a, b in zip(ticks, ticks[1:])]
        uses = [row for row in rows if row["packet"] == "USE"]
        movements = [row for row in rows if row["packet"] == "MOVE"]
        by_tick = Counter(row["wire_tick"] for row in movements)
        trial = {"baseline": name.startswith("manual") or "-manual-" in name,
                 "packet_sha256": hashlib.sha256(file.read_bytes()).hexdigest(),
                 "packet_counts": dict(Counter(row["packet"] for row in rows)),
                 "uses": uses, "multiple_movement_frames": {key: count for key, count in by_tick.items() if count > 1},
                 "tick_end_gaps_ms": {"min": min(gaps) if gaps else None, "max": max(gaps) if gaps else None,
                                      "under_10": sum(gap < 10 for gap in gaps), "over_200": sum(gap > 200 for gap in gaps)},
                 "flags": []}
        server = directory / (name + "-server.txt")
        if server.is_file():
            trial["flags"] = [{"line": line, "check": match[1]} for line in server.read_text(encoding="utf-8-sig").splitlines()
                              if (match := flag_pattern.search(line))]
        anchor_file = file.with_name(file.name + ".clock.json")
        if anchor_file.is_file():
            anchor = json.loads(anchor_file.read_text(encoding="utf-8"))
            # Console timestamps only resolve whole seconds. Keep the whole second,
            # and label this correlation rather than asserting a causative packet.
            for flag in trial["flags"]:
                match = re.search(r"\[(\d{2}:\d{2}:\d{2})\]", flag["line"])
                if not match:
                    continue
                wall = datetime.fromtimestamp(anchor["wall_millis"] / 1000)
                stamp = datetime.combine(wall.date(), datetime.strptime(match[1], "%H:%M:%S").time()).timestamp() * 1000
                flag["packet_context_resolution"] = "one-second console clock; correlation only"
                flag["packets_in_console_second"] = [row for row in rows if stamp <= anchor["wall_millis"]
                        + (int(row["nanoseconds"]) - anchor["nanoseconds"]) / 1e6 < stamp + 1000]
        projectile = directory / (name + "-projectiles.json")
        if projectile.is_file():
            trial["projectiles"] = json.loads(projectile.read_text(encoding="utf-8-sig"))
        report["trials"][name] = trial
    full = directory / "run-lifecycle-server.log"
    if not full.exists():
        full = directory / "run-server.log"
    if not full.exists():
        full = directory / "server.log"
    if full.is_file():
        # Exact log order determines the window; no wall-clock-second guesswork.
        window = "setup"
        for ordinal, line in enumerate(full.read_text(encoding="utf-8-sig").splitlines(), 1):
            if match := re.search(r"PCHECK (PREPARE|START|END|POSITIVE-CONTROL|CONTROL-END)(?: ([a-zA-Z0-9_-]+))?", line):
                window = (match[2] or ("cleanup" if match[1] == "CONTROL-END" else "positive-control")) + ":" + match[1].lower()
            if match := flag_pattern.search(line):
                report["all_flags"].append({"line_number": ordinal, "window": window, "check": match[1], "line": line})
        report["full_log_flag_counts"] = dict(Counter(row["check"] for row in report["all_flags"]))
    if observer:
        with observer.open(encoding="utf-8-sig", newline="") as stream:
            rows = list(csv.DictReader(stream, delimiter="\t"))
        report["observer_sha256"] = hashlib.sha256(observer.read_bytes()).hexdigest()
        intervals = [(name, trial["projectiles"]["start_nanos"], trial["projectiles"]["end_nanos"])
                     for name, trial in report["trials"].items() if "projectiles" in trial
                     and "start_nanos" in trial["projectiles"] and "end_nanos" in trial["projectiles"]]
        report["observer_scope"] = "Entire supplied file retained; measured_trial uses this run's exact server monotonic intervals."
        report["observer_errors"] = [row for row in rows if row["event"] == "OBSERVER_ERROR"]
        report["violation_context"] = []
        for index, row in enumerate(rows):
            if row["event"] != "GRIM_FLAG":
                continue
            now = int(row["nanos"])
            context = [previous for previous in rows[max(0, index - 120):index + 1]
                       if 0 <= now - int(previous["nanos"]) <= 300_000_000]
            following = [later for later in rows[index + 1:index + 121]
                         if 0 <= int(later["nanos"]) - now <= 300_000_000]
            measured = [name for name, start, end in intervals if start <= now <= end]
            report["violation_context"].append({"flag": row, "measured_trial": measured,
                    "preceding_300ms": context, "following_300ms": following,
                    "context_row_limit_each_direction": 120})
    return report


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    parser.add_argument("--observer", type=Path)
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    report = analyze(args.directory, args.observer)
    (args.output or args.directory / "packet-analysis.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"trials": len(report["trials"]), "all_flags": report.get("full_log_flag_counts", {})}))
