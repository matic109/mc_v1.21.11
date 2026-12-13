"""Summarize retained observations without hiding baseline or control flags."""
import json
import re
import sys
from pathlib import Path


def baseline(name):
    return name.startswith("manual") or "-manual-" in name


def summarize(directory: Path) -> dict:
    checks = (directory / "checks.txt").read_text(encoding="utf-8-sig")
    trials = {}
    for name, pearls, charges, matched in re.findall(
        r"OBSERVED: ([^:]+): expected server uses=(\d+)/(\d+), matched=(true|false)", checks
    ):
        trials[name] = {"expected_pearls": int(pearls), "expected_charges": int(charges), "matched": matched == "true"}
    for name, count in re.findall(r"OBSERVED: ([^:]+): (\d+) Grim violation line\(s\)", checks):
        trials.setdefault(name, {})["flags"] = int(count)
    for name, uses, conflicts, gap in re.findall(
        r"PACKETS: ([^:]+): uses=(\d+), slot-after-use=(\d+), tick-end gap=(-?\d+)", checks
    ):
        trials.setdefault(name, {}).update(outgoing_uses=int(uses), conflicting_slots=int(conflicts), wire_gap=int(gap))
    flag_pattern = re.compile(r"PearlCheck (?:failed|violated) ([^ ]+)")
    flags = []
    for name in trials:
        excerpt = directory / f"{name}-server.txt"
        if excerpt.exists():
            flags.extend({"window": name, "baseline": baseline(name), "line": line}
                         for line in excerpt.read_text(encoding="utf-8-sig").splitlines() if flag_pattern.search(line))
    control_file = directory / "positive-control-server.txt"
    control = []
    if control_file.exists():
        control = [line for line in control_file.read_text(encoding="utf-8-sig").splitlines() if flag_pattern.search(line)]
    full_log = directory / "server.log"
    full_flags = []
    if full_log.exists():
        full_flags = [line for line in full_log.read_text(encoding="utf-8-sig").splitlines() if flag_pattern.search(line)]
    run_log = directory / "run-server.log"
    run_flags = []
    if run_log.exists():
        run_flags = [line for line in run_log.read_text(encoding="utf-8-sig").splitlines() if flag_pattern.search(line)]
    config_file = directory / "grim-config.yml"
    config = config_file.read_text(encoding="utf-8-sig") if config_file.exists() else ""
    experimental = re.search(r"^experimental-checks: (true|false)$", config, re.M)
    return {
        "path": str(directory),
        "status": (directory / "result.txt").read_text(encoding="utf-8-sig").strip(),
        "experimental": experimental[1] == "true" if experimental else None,
        "trials": trials,
        "baseline_trials": sum(baseline(name) for name in trials),
        "module_trials": sum(not baseline(name) for name in trials),
        "module_flags": sum(trial.get("flags", 0) for name, trial in trials.items() if not baseline(name)),
        "baseline_flags": sum(trial.get("flags", 0) for name, trial in trials.items() if baseline(name)),
        "unexpected_sequences": [name for name, trial in trials.items() if trial.get("matched") is False],
        "measured_flags": flags,
        "positive_control_flags": control,
        "full_server_log_flags_including_other_runs_and_preparation": full_flags,
        "this_run_flags_including_setup_cleanup_baseline_and_control": run_flags,
        "retained_excerpt_module_flags": sum(not flag["baseline"] for flag in flags),
        "retained_excerpt_baseline_flags": sum(flag["baseline"] for flag in flags),
        "comparison_skips": [line for line in checks.splitlines() if line.startswith("NOT_COMPARED:")],
    }


if __name__ == "__main__":
    if len(sys.argv) < 2:
        raise SystemExit("Pass one or more report directories")
    for argument in sys.argv[1:]:
        path = Path(argument)
        result = summarize(path)
        (path / "summary.json").write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print(f"{path}: {result['status']}; module={result['module_trials']}, baseline={result['baseline_trials']}, "
              f"module_flags={result['module_flags']}, baseline_flags={result['baseline_flags']}, "
              f"unexpected_sequences={len(result['unexpected_sequences'])}, control_flags={len(result['positive_control_flags'])}")
