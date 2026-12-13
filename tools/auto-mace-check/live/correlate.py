"""Built by Olivia — https://discord.gg/TuYdwURgMH
Join real dispatch, receipt, decisions and passive failures without discarding windows.
"""
import csv
import hashlib
import json
from pathlib import Path
import sys

REPO = Path(__file__).resolve().parents[3]


def main(root):
    destination = root / "correlation.json"
    if destination.exists():
        raise RuntimeError("Existing correlation retained")
    analysis_file = root / "analysis.json"
    analysis = json.loads(analysis_file.read_text())
    inputs = [analysis_file]
    observations = []
    for name in analysis["observation_files"]:
        path = root / "server/plugins/MaceObserver" / name
        inputs.append(path)
        with path.open(encoding="utf-8") as source:
            observations.extend(csv.DictReader(source, delimiter="\t"))
    observations.sort(key=lambda row: int(row["nanos"]))
    packets = {}
    for role in ("attacker", "target"):
        rows = []
        for path in (root / role).glob("packets-*.tsv"):
            inputs.append(path)
            with path.open(encoding="utf-8") as source:
                rows.extend(csv.DictReader(source, delimiter="\t"))
        packets[role] = sorted(rows, key=lambda row: int(row["nanos"]))
    path = root / "attacker/opportunities.jsonl"
    if path.exists():
        inputs.append(path)
        opportunities = [json.loads(line) for line in path.read_text().splitlines() if line.strip()]
    elif analysis.get("production_hooks_removed_control") and analysis.get("selected_cases") == "none" and analysis.get("latency_cases") == "none":
        opportunities = []
    else:
        raise RuntimeError("Missing AutoMace decision observations: " + str(path))
    attacks = []
    for packet in packets["attacker"]:
        if packet["direction"] != "out" or packet["packet"] != "INTERACT_ENTITY" or packet["details"] != "action=attack":
            continue
        moment = int(packet["nanos"])
        decisions = [row for row in opportunities if row["nanos"] <= moment and row["revision"] == packet["revision"]]
        preceding = [row for row in packets["attacker"] if row["direction"] == "out" and row["packet"] == "MOVE"
                     and int(row["nanos"]) <= moment]
        attacks.append({"client_attack": packet, "decision": decisions[-1] if decisions else None,
                        "last_dispatched_movement": preceding[-1] if preceding else None,
                        "server_context": [row for row in observations if row["event"] != "TICK"
                                           and moment - 150_000_000 <= int(row["nanos"]) <= moment + 750_000_000]})
    failures = []
    for flag in analysis.get("ordinary_ncp_flags", []) + analysis.get("ordinary_grim_flags", []):
        moment = int(flag["nanos"])
        role = "attacker" if flag["player"] == "Maceattacker" else "target"
        failures.append({"flag": flag,
                         "server_context": [row for row in observations if row["player"] == flag["player"]
                                            and moment - 500_000_000 <= int(row["nanos"]) <= moment + 100_000_000],
                         "client_context": [row for row in packets[role]
                                            if moment - 500_000_000 <= int(row["nanos"]) <= moment + 100_000_000]})
    result = {"attribution": "Built by Olivia — https://discord.gg/TuYdwURgMH", "attacks": attacks,
               "passive_failures": failures,
               "production_decisions_expected": not analysis.get("production_hooks_removed_control", False),
              "inputs": [{"path": path.relative_to(REPO).as_posix(),
                          "sha256": hashlib.sha256(path.read_bytes()).hexdigest()} for path in inputs],
              "interpretation": "Window membership and post-hit timing alone do not establish causation."}
    destination.write_text(json.dumps(result, indent=2), encoding="utf-8")
    print(destination)


if __name__ == "__main__":
    main(REPO / sys.argv[1])
