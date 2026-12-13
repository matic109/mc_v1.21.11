"""Built by Olivia — https://discord.gg/TuYdwURgMH
Summarize matched controls, preserving all failures and fingerprint differences.
"""
import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path

REPO = Path(__file__).resolve().parents[3]


def main(args):
    output = REPO / args.output
    output.mkdir(exist_ok=False)
    runs = []
    for name in args.runs:
        path = REPO / "build/auto-mace-live/reports" / name / "analysis.json"
        analysis = json.loads(path.read_text())
        ordinary = analysis.get("ordinary_ncp_flags", []) + analysis.get("ordinary_grim_flags", [])
        runs.append({"run": name, "analysis_sha256": hashlib.sha256(path.read_bytes()).hexdigest(),
                     "exe_sha256": analysis["exe_sha256"], "complete": analysis["complete"],
                     "hooks_removed": analysis["production_hooks_removed_control"],
                     "driver_source_changes": analysis.get("driver_source_changes", []),
                     "ordinary_console_lines": len(analysis["ordinary_flags"]),
                     "ordinary_passive_events": len(ordinary),
                     "passive_by_window_player": dict(Counter(flag["window"] + "/" + flag["player"] for flag in ordinary)),
                     "positive_control_pass": analysis["positive_control_pass"],
                     "trials": [{"name": trial["name"], "baseline": trial["baseline"],
                                 "functional_result": trial["functional_result"],
                                 "passive_events": len(trial["ncp_flags"]) + len(trial.get("grim_flags", [])),
                                 "launch": {key: trial.get("launch_state", {}).get(key) for key in ("x", "y", "z", "vx", "vy", "vz", "ground")}}
                                for trial in analysis["trials"]]})
    launches = [tuple(trial["launch"].get(key) for key in ("x", "y", "z")) for run in runs for trial in run["trials"]]
    result = {"attribution": "Built by Olivia — https://discord.gg/TuYdwURgMH", "runs": runs,
              "same_executable": len({run["exe_sha256"] for run in runs}) == 1,
              "all_inputs_frozen": all(not run["driver_source_changes"] for run in runs),
              "all_complete": all(run["complete"] for run in runs),
              "launch_positions": sorted(set(launches)),
              "interpretation": "Controls with flags remain failures. Matching windows alone do not prove a module caused a violation."}
    (output / "controls.json").write_text(json.dumps(result, indent=2), encoding="utf-8")
    lines = ["Built by Olivia — https://discord.gg/TuYdwURgMH", "", "# Matched NCP controls", "",
             "| Run | Complete | Hooks removed | Console lines | Passive events | Control detected | Frozen inputs |",
             "| --- | --- | --- | ---: | ---: | --- | --- |"]
    for run in runs:
        lines.append(f"| `{run['run']}` | {run['complete']} | {run['hooks_removed']} | {run['ordinary_console_lines']} | "
                     f"{run['ordinary_passive_events']} | {run['positive_control_pass']} | {not run['driver_source_changes']} |")
    lines.extend(["", f"Same executable: {result['same_executable']}. Launch positions: {result['launch_positions']}.", "",
                  result["interpretation"]])
    (output / "controls.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(output)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", required=True)
    parser.add_argument("--runs", nargs="+", required=True)
    main(parser.parse_args())
