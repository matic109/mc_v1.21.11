"""Built by Olivia — https://discord.gg/TuYdwURgMH"""
import argparse
import csv
import hashlib
import json
from pathlib import Path
import re
from collections import Counter
from datetime import datetime, timezone


def read(path):
    return path.read_text(encoding="utf-8-sig") if path.is_file() else ""


def file_identity(path, repo):
    return {"path": path.relative_to(repo).as_posix(), "size": path.stat().st_size,
            "sha256": hashlib.sha256(path.read_bytes()).hexdigest()}


def baseline(name):
    return name.startswith("manual") or "-manual-" in name


def projectile_totals(projectiles):
    totals = {}
    for label, selected in (("baseline", True), ("module", False)):
        rows = [row for name, row in projectiles.items() if baseline(name) == selected]
        totals[label] = {"observed_trials": len(rows), **{
            key: sum(row.get(key, 0) for row in rows)
            for key in ("pearls", "charges", "pearl_charge_hits", "pearl_block_hits", "pearl_teleports")},
            "largest_upward_velocity_increase": max((row.get("largest_upward_velocity_increase", 0) for row in rows), default=0)}
    return totals


def session_audit(path, matrices, repo, candidate_paths):
    text = read(path)
    if not text:
        return {"available": False, "candidate_reports_located": False, "flags_outside_report_slices": []}
    ranges = []
    for row in matrices:
        excerpt = read(repo / row["path"] / "run-lifecycle-server.log") or read(repo / row["path"] / "run-server.log")
        if excerpt and (start := text.find(excerpt)) >= 0:
            ranges.append({"path": row["path"], "start": start, "end": start + len(excerpt)})
    ranges.sort(key=lambda row: row["start"])
    flags = []
    offset = 0
    for number, line in enumerate(text.splitlines(keepends=True), 1):
        match = re.search(r"PearlCheck (?:failed|violated) ([^ ]+)", line)
        if match and not any(row["start"] <= offset < row["end"] for row in ranges):
            before = [row for row in ranges if row["end"] <= offset]
            after = [row for row in ranges if row["start"] > offset]
            adjacent = ([before[-1]["path"]] if before else []) + ([after[0]["path"]] if after else [])
            flags.append({"line_number": number, "line": line.rstrip(), "check": match[1],
                          "adjacent_reports": adjacent,
                          "candidate_acceptance_failure": bool(set(adjacent) & set(candidate_paths))})
        offset += len(line)
    return {"available": True, "path": path.relative_to(repo).as_posix(),
            "sha256": hashlib.sha256(path.read_bytes()).hexdigest(), "located_report_slices": ranges,
            "candidate_reports_located": bool(candidate_paths) and set(candidate_paths) <= {row["path"] for row in ranges},
            "flags_outside_report_slices": flags,
             "candidate_flags_outside_report_slices": [row for row in flags if row["candidate_acceptance_failure"]]}


def observer_session_audit(directory, matrices, candidate_paths):
    intervals = []
    for matrix_row in matrices:
        context = matrix_row.get("synchronized_context")
        if context and context.get("window_source") == "lifecycle-clock.json":
            intervals.append({"path": matrix_row["path"], "start": context["server_interval_nanos"][0],
                              "end": context["server_interval_nanos"][1]})
    intervals.sort(key=lambda row: row["start"])
    outside = []
    inputs = []
    for source in sorted(directory.glob("events-*.tsv")):
        with source.open(encoding="utf-8-sig", newline="") as stream:
            rows = list(csv.DictReader(stream, delimiter="\t"))
        if not any(row["event"] == "CLOCK" for row in rows):
            continue
        inputs.append({"file": source.name, "sha256": hashlib.sha256(source.read_bytes()).hexdigest()})
        for row in rows:
            if row["event"] != "GRIM_FLAG":
                continue
            stamp = int(row["nanos"])
            if any(interval["start"] <= stamp <= interval["end"] for interval in intervals):
                continue
            before = [interval for interval in intervals if interval["end"] < stamp]
            after = [interval for interval in intervals if interval["start"] > stamp]
            adjacent = ([before[-1]["path"]] if before else []) + ([after[0]["path"]] if after else [])
            outside.append({"source": source.name, "event": row, "adjacent_reports": adjacent,
                            "candidate_acceptance_failure": bool(set(adjacent) & set(candidate_paths))})
    return {"available": bool(inputs), "inputs": inputs, "flags_outside_lifecycle_intervals": outside,
            "candidate_flags_outside_lifecycle_intervals": [row for row in outside if row["candidate_acceptance_failure"]]}


def matrix(path, repo):
    checks = read(path / "checks.txt")
    sampled = re.findall(r"OBSERVED: ([^:]+): (\d+) Grim violation line\(s\)", checks)
    log = read(path / "run-lifecycle-server.log")
    log_source = "run-lifecycle-server.log"
    if not log:
        log = read(path / "run-server.log")
        log_source = "run-server.log"
    if not log:
        log = read(path / "server.log")
        # Earlier harnesses only retained cumulative logs. Mark this explicitly.
        log_source = "server.log (cumulative; may include preceding runs)"
    windows = []
    window = "setup"
    for line in log.splitlines():
        if match := re.search(r"PCHECK (PREPARE|START|END|POSITIVE-CONTROL|CONTROL-END)(?: ([a-zA-Z0-9_-]+))?", line):
            window = (match[2] or ("cleanup" if match[1] == "CONTROL-END" else "positive-control")) + ":" + match[1].lower()
        if match := re.search(r"PearlCheck (?:failed|violated) ([^ ]+)", line):
            windows.append({"window": window, "check": match[1], "line": line})
    ordinary = [row for row in windows if not row["window"].startswith("positive-control:")]
    unexpected_control = [row for row in windows if row["window"].startswith("positive-control:")
                           and row["check"].rstrip("*") not in ("BadPacketsD", "invalid_pitch")]
    projectile_files = sorted(path.glob("*-projectiles.json"))
    projectiles = {file.name.removesuffix("-projectiles.json"): json.loads(read(file)) for file in projectile_files}
    executable = []
    text = read(path / "tested-artifacts.txt")
    for block in re.split(r"(?:\r?\n){2,}", text):
        if ".exe" in block:
            executable.append(block.strip())
    executable_hashes = [value.lower() for block in executable
                          for value in re.findall(r"^Hash\s*:\s*([a-f0-9]{64})", block, re.I | re.M)]
    context_file = path / "synchronized-context.json"
    context = json.loads(read(context_file)) if context_file.is_file() else None
    context_inputs_match = bool(context)
    if context:
        for source in context["observer_inputs"]:
            source_path = Path(source.get("path", path / source["file"]))
            context_inputs_match &= source_path.is_file() and hashlib.sha256(source_path.read_bytes()).hexdigest() == source["sha256"]
        for source in context["connection_inputs"]:
            source_path = path / source["file"]
            context_inputs_match &= source_path.is_file() and hashlib.sha256(source_path.read_bytes()).hexdigest() == source["sha256"]
            clock_path = source_path.with_name(source_path.name + ".clock.json")
            context_inputs_match &= clock_path.is_file() and json.loads(read(clock_path)) == source["anchor"]
    return {"path": path.relative_to(repo).as_posix(), "status": read(path / "result.txt").strip() or "MISSING",
            "native": read(path / "native-result.txt").strip() or "MISSING",
            "passing_assertions": sum(line.startswith("PASS:") for line in checks.splitlines()),
            "completed_trials": len(sampled),
            "completed_trial_names": [name for name, _ in sampled],
            "sampled_module_flags": sum(int(count) for name, count in sampled if not baseline(name)),
            "sampled_baseline_flags": sum(int(count) for name, count in sampled if baseline(name)),
            "baseline_trials": sum(baseline(name) for name, _ in sampled),
            "module_trials": sum(not baseline(name) for name, _ in sampled),
            "all_retained_flags": windows, "ordinary_retained_flag_counts": dict(Counter(row["check"] for row in ordinary)),
            "unexpected_control_flags": unexpected_control,
            "log_source": log_source, "projectiles": projectiles, "projectile_totals": projectile_totals(projectiles),
            "tested_executable_records": executable,
            "tested_executable_sha256": executable_hashes,
            "failures": [line for line in checks.splitlines() if line.startswith(("ERROR:", "FAIL:", "FAILURE_STATE:"))],
            "control_detected": "PASS: Positive control detected" in checks,
            "stress_exercised": [line for line in checks.splitlines() if line.startswith("EXERCISED:")],
             "native_checks": read(path / "native-checks.txt").splitlines(),
             "connection_packet_traces": [file.name for file in sorted(path.glob("connection-*-packets.tsv"))],
             "configuration_sha256": {name: hashlib.sha256((path / name).read_bytes()).hexdigest()
                                       for name in ("grim-config.yml", "grim-punishments.yml", "ops.json", "permissions.yml")
                                       if (path / name).is_file()},
             "synchronized_context": context, "context_inputs_match": context_inputs_match}


def local(path, repo):
    checks = read(path / "checks.txt")
    return {"path": path.relative_to(repo).as_posix(), "status": read(path / "result.txt").strip() or "MISSING",
            "native": read(path / "native-result.txt").strip() or None,
            "assertions": sum(line.startswith("PASS:") for line in checks.splitlines()),
            "scenarios": len(re.findall(r"^PASS: [^:]+: player alive before activation", checks, re.M)),
            "failures": [line for line in checks.splitlines() if line.startswith(("FAIL:", "ERROR:"))],
            "native_failures": [line for line in read(path / "native-checks.txt").splitlines()
                                if line.startswith(("FAIL:", "ERROR:"))]}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", default="build/pearl-reliability-review/20261212", type=Path)
    parser.add_argument("--executable", default="launcher/dist/PearlCatch-reliability-20261212.exe", type=Path)
    parser.add_argument("--matrix-pattern", default="*")
    parser.add_argument("--candidate-stamp", default="acceptance-candidate-20261212-v2")
    parser.add_argument("--baseline-stamp", default="acceptance-baseline-20261212-v2")
    parser.add_argument("--baseline-executable", default="launcher/dist/PearlCatch-baseline-20261212.exe", type=Path)
    args = parser.parse_args()
    repo = Path(__file__).resolve().parents[2]
    root = (repo / args.root).resolve()
    executable = file_identity(repo / args.executable, repo)
    baseline_executable = file_identity(repo / args.baseline_executable, repo)
    reports = repo / "build/pearl-anticheat-check/reports"
    matrices = [matrix(path, repo) for path in sorted(reports.glob(args.matrix_pattern)) if path.is_dir()]
    local_results = [local(root / name, repo) for name in ("before-duplicate-callback", "after-duplicate-callback", "full-pearl", "full-auto-mace", "auto-mace-isolated", "runtime", "runtime-isolated", "runtime-profile-corrected", "runtime-final")]
    payload_path = root / "final-payload.json"
    payload = json.loads(read(payload_path)) if payload_path.is_file() else None
    final_matrices = [row for row in matrices if row["path"].rsplit("/", 1)[-1]
                      in (args.candidate_stamp + "-standard", args.candidate_stamp + "-experimental")]
    audit = session_audit(root / "server-final.log", matrices, repo, [row["path"] for row in final_matrices])
    passive_audit = observer_session_audit(root / "server-observer-final", matrices,
                                          [row["path"] for row in final_matrices])
    baseline_matrices = [row for row in matrices if row["path"].rsplit("/", 1)[-1]
                         in (args.baseline_stamp + "-standard", args.baseline_stamp + "-experimental")]
    comparison_complete = len(final_matrices) == len(baseline_matrices) == 2 and all(
        before["completed_trials"] == after["completed_trials"] == 100
        and len(set(before["completed_trial_names"])) == 100
        and before["completed_trial_names"] == after["completed_trial_names"]
        and before["baseline_trials"] == after["baseline_trials"] == 12
        and before["module_trials"] == after["module_trials"] == 88
        and len(before["configuration_sha256"]) == 4
        and before["configuration_sha256"] == after["configuration_sha256"]
        and before["tested_executable_sha256"] == [baseline_executable["sha256"]]
        and after["tested_executable_sha256"] == [executable["sha256"]]
        for before, after in zip(baseline_matrices, final_matrices))
    anticheat_pass = len(final_matrices) == 2 and all(row["status"] == "NO_MODULE_FLAGS_OBSERVED"
            and row["native"] == "PASS" and row["completed_trials"] == 100 and row["control_detected"]
            and len(set(row["completed_trial_names"])) == 100 and row["baseline_trials"] == 12
            and row["module_trials"] == 88 and not row["ordinary_retained_flag_counts"]
              and not row["unexpected_control_flags"] and row["log_source"] == "run-lifecycle-server.log"
             and row["context_inputs_match"] and row["synchronized_context"]["observer_reaches_lifecycle_end"]
             and row["synchronized_context"]["window_source"] == "lifecycle-clock.json"
             and not row["synchronized_context"]["ordinary_flag_counts"]
             and not row["synchronized_context"]["observer_errors"]
             and any(flag["expected_detection_control"] for flag in row["synchronized_context"]["flags"])
             and row["tested_executable_sha256"] == [executable["sha256"]] for row in final_matrices)
    anticheat_pass = anticheat_pass and comparison_complete and audit["available"] and audit["candidate_reports_located"] \
            and not audit["candidate_flags_outside_report_slices"] and passive_audit["available"] \
            and not passive_audit["candidate_flags_outside_lifecycle_intervals"]
    candidate_attempts = [row for row in matrices if executable["sha256"] in row["tested_executable_sha256"]]
    candidate_history_flags = [{"path": row["path"], "ordinary_console_flags": row["ordinary_retained_flag_counts"],
                                "unexpected_control_flags": row["unexpected_control_flags"],
                                "ordinary_passive_flags": (row["synchronized_context"] or {}).get("ordinary_flag_counts", {})}
                               for row in candidate_attempts if row["ordinary_retained_flag_counts"]
                               or row["unexpected_control_flags"]
                               or (row["synchronized_context"] or {}).get("ordinary_flag_counts")]
    anticheat_pass = anticheat_pass and not candidate_history_flags
    report = {"attribution": "Built by Olivia — https://discord.gg/TuYdwURgMH",
              "recorded_utc": datetime.now(timezone.utc).isoformat(), "local": local_results,
              "matrices": matrices, "final_payload": payload,
               "executable": executable, "baseline_executable": baseline_executable,
               "baseline_comparison_complete": comparison_complete,
               "candidate_artifact_attempts": [row["path"] for row in candidate_attempts],
               "candidate_artifact_historical_flags": candidate_history_flags,
              "historical_evidence": "build/module-compatibility-review/final-verification.json",
              "production_change": file_identity(root / "production-change.diff", repo),
               "session_audit": audit, "observer_session_audit": passive_audit,
              "seeded_gameplay_observations": [line for line in read(root / "full-pearl/checks.txt").splitlines()
                      if line.startswith(("MEASURE:", "COLLISION:", "NOT_COMPARED:"))],
              "anticheat_criteria_pass": anticheat_pass,
              "limits": ["Compatibility is limited to the recorded executable, pinned Paper/Grim and measured fixtures.",
                         "Historical flag causes cannot be reconstructed from missing packet/server timing observations.",
                         "Projectile creation, collision, positive velocity changes and teleportation are distinct outcomes."]}
    (root / "evidence.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"anticheat_criteria_pass": anticheat_pass, "baseline_comparison_complete": comparison_complete,
                      "local": local_results, "matrices": [{key: row[key] for key in ("path", "status", "completed_trials", "passing_assertions", "sampled_module_flags", "sampled_baseline_flags", "ordinary_retained_flag_counts", "control_detected")} for row in matrices]}, indent=2))
