"""Built by Olivia — https://discord.gg/TuYdwURgMH

Correlate passive server events and complete client traces without removing flags.
"""
import argparse
import csv
import hashlib
import json
from collections import Counter
from datetime import datetime
from pathlib import Path
import re


def fields(text):
    return dict(re.findall(r"(?:^|,)([\w]+)=([^,]*)", text))


def read_json(path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


def nanos_at_wall(stamp, anchor):
    return anchor["nanoseconds"] + (stamp - anchor["wall_millis"]) * 1_000_000


def correlate(directory, observer_directory=None):
    traces = []
    for file in sorted(directory.glob("connection-*-packets.tsv")):
        anchor_file = file.with_name(file.name + ".clock.json")
        if not anchor_file.is_file():
            continue
        with file.open(encoding="utf-8-sig", newline="") as stream:
            rows = list(csv.DictReader(stream, delimiter="\t"))
        traces.append({"file": file.name, "rows": rows, "anchor": read_json(anchor_file),
                       "sha256": hashlib.sha256(file.read_bytes()).hexdigest()})
    observations = []
    observer_inputs = []
    for file in sorted((observer_directory or directory).glob("events-*.tsv")):
        with file.open(encoding="utf-8-sig", newline="") as stream:
            rows = list(csv.DictReader(stream, delimiter="\t"))
        # Old cumulative snapshots remain evidence but cannot supply modern before-check taps.
        if not any(row["event"] == "CLOCK" for row in rows):
            continue
        observations.extend(rows)
        observer_inputs.append({"file": file.name, "path": str(file.resolve()),
                                "sha256": hashlib.sha256(file.read_bytes()).hexdigest()})
    observations.sort(key=lambda row: int(row["nanos"]))
    clocks = [row for row in observations if row["event"] == "CLOCK"]
    if not clocks:
        raise ValueError("No anchored server observer file was retained")
    anchor_values = fields(clocks[0]["details"])
    server_anchor = {key: int(anchor_values[key]) for key in ("wall_millis", "nanoseconds")}
    lifecycle = directory / "lifecycle-clock.json"
    if lifecycle.is_file():
        window = read_json(lifecycle)
        start_ms = datetime.fromisoformat(window["startedUtc"].replace("Z", "+00:00")).timestamp() * 1000
        end_ms = datetime.fromisoformat(window["completedUtc"].replace("Z", "+00:00")).timestamp() * 1000
        window_source = "lifecycle-clock.json"
    else:
        checks = (directory / "checks.txt").read_text(encoding="utf-8-sig")
        match = re.search(r"RUN: ([^,]+)", checks)
        if not match:
            raise ValueError("Missing run clock; refusing to assign cumulative flags to this attempt")
        start_ms = datetime.fromisoformat(match[1].replace("Z", "+00:00")).timestamp() * 1000
        end_ms = max((trace["anchor"]["wall_millis"] +
                     (int(row["nanoseconds"]) - trace["anchor"]["nanoseconds"]) / 1e6
                     for trace in traces for row in trace["rows"]), default=start_ms)
        window_source = "RUN instant through last retained client write; shutdown coverage unavailable"
        lifecycle_log = directory / "run-lifecycle-server.log"
        if lifecycle_log.is_file():
            end_ms = lifecycle_log.stat().st_mtime_ns / 1_000_000
            window_source = "RUN instant through lifecycle log filesystem write time; retained metadata"
    start = nanos_at_wall(start_ms, server_anchor)
    end = nanos_at_wall(end_ms, server_anchor)
    intervals = []
    for file in sorted(directory.glob("*-projectiles.json")):
        summary = read_json(file)
        if "start_nanos" in summary and "end_nanos" in summary:
            intervals.append((file.name.removesuffix("-projectiles.json"), summary["start_nanos"], summary["end_nanos"]))
    flags = []
    for index, row in enumerate(observations):
        now = int(row["nanos"])
        if row["event"] != "GRIM_FLAG" or not start <= now <= end:
            continue
        detail = fields(row["details"])
        preceding = [previous for previous in observations[max(0, index - 160):index]
                     if 0 <= now - int(previous["nanos"]) <= 400_000_000]
        incoming = next((previous for previous in reversed(preceding)
                         if previous["event"].startswith("BEFORE_CHECKS_")), None)
        packet_fields = fields(incoming["details"]) if incoming else {}
        expected_control = (row["window"] == "positive-control"
                            and detail.get("check", "").rstrip("*") in ("BadPacketsD", "invalid_pitch")
                            and packet_fields.get("look") == "true"
                            and packet_fields.get("pitch") in ("100.0", "100"))
        balance = int(detail["timerBalanceRealTime"]) if "timerBalanceRealTime" in detail else None
        flag = {"event": row, "trial_intervals": [name for name, left, right in intervals if left <= now <= right],
                "expected_detection_control": expected_control,
                "last_packet_before_checks": incoming,
                "balance_ahead_of_event_ms": (balance - now) / 1e6 if balance is not None else None,
                "server_preceding_400ms": preceding,
                "server_following_400ms": [later for later in observations[index + 1:index + 161]
                                           if 0 <= int(later["nanos"]) - now <= 400_000_000],
                "client_preceding_400ms": []}
        # Millisecond wall-clock anchors align independent JVMs. This is a bounded
        # neighborhood, not a claim that the nearest write caused a server flag.
        wall = server_anchor["wall_millis"] + (now - server_anchor["nanoseconds"]) / 1e6
        for trace in traces:
            client_now = nanos_at_wall(wall, trace["anchor"])
            nearby = [packet for packet in trace["rows"] if 0 <= client_now - int(packet["nanoseconds"]) <= 400_000_000]
            if nearby:
                flag["client_preceding_400ms"].append({"file": trace["file"], "packets": nearby})
        flags.append(flag)
    errors = [row for row in observations if (row["event"] == "OBSERVER_ERROR" or "observer_error=" in row["details"])
              and start <= int(row["nanos"]) <= end]
    return {"attribution": "Built by Olivia — https://discord.gg/TuYdwURgMH", "path": str(directory),
            "clock_resolution": "wall clock millisecond anchors; contexts are correlation, not causal proof",
            "window_source": window_source,
            "observer_reaches_lifecycle_end": int(observations[-1]["nanos"]) >= end,
            "server_interval_nanos": [start, end], "observer_inputs": observer_inputs,
            "connection_inputs": [{key: value for key, value in trace.items() if key != "rows"} for trace in traces],
            "flag_counts": dict(Counter(fields(row["event"]["details"]).get("check") for row in flags)),
            "ordinary_flag_counts": dict(Counter(fields(row["event"]["details"]).get("check")
                                                   for row in flags if not row["expected_detection_control"])),
            "flags": flags, "observer_errors": errors}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    parser.add_argument("--observer-dir", type=Path, help="Complete archived observer session, including shutdown")
    args = parser.parse_args()
    result = correlate(args.directory, args.observer_dir)
    (args.directory / "synchronized-context.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"flags": result["flag_counts"], "observer_errors": len(result["observer_errors"])}))
