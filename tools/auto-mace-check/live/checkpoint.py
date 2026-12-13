"""Built by Olivia — https://discord.gg/TuYdwURgMH
Preserve the incoming working state before a new verification attempt.
"""
import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import subprocess
import zipfile

REPO = Path(__file__).resolve().parents[3]


def fingerprint(path):
    return {"path": path.relative_to(REPO).as_posix(), "bytes": path.stat().st_size,
            "sha256": hashlib.file_digest(path.open("rb"), "sha256").hexdigest()}


def main(name):
    output = REPO / "build/auto-mace-live" / name
    output.mkdir(exist_ok=False)
    sources = set()
    for directory in ("src/main", "launcher/agent", "launcher/runtime", "launcher/runtime-check",
                      "tools/auto-mace-check", "tools/pearl-catch-check", "configs"):
        sources.update(path for path in (REPO / directory).rglob("*")
                       if path.is_file() and "__pycache__" not in path.parts and path.suffix != ".pyc")
    sources.update(path for path in (REPO / "launcher").glob("*") if path.is_file())
    sources.update(REPO / name for name in ("build.gradle", "settings.gradle", "gradle.properties",
                                            "gradlew.bat", ".gitignore", "README.md"))
    sources = sorted(path for path in sources if path.is_file())
    artifacts = sorted((REPO / "launcher/dist").glob("*.exe"))
    configs = set()
    plugins = set()
    for server in (REPO / "build").glob("*/**/plugins"):
        if "reports" in server.parts or "drivers" in server.parts:
            continue
        plugins.update(server.glob("*.jar"))
    for mode in ("grim", "ncp"):
        root = REPO / "build/auto-mace-live" / mode
        configs.update(path for path in root.glob("*.yml"))
        configs.update(path for path in root.glob("*.json"))
        configs.update(path for path in root.glob("*.properties"))
        configs.update(path for path in (root / "plugins").rglob("*")
                       if path.is_file() and path.suffix in (".yml", ".yaml")
                       and "MaceObserver" not in path.parts)
    old = json.loads((REPO / "build/auto-mace-live/report-20261212-08/evidence.json").read_text(encoding="utf-8-sig"))
    historical = {item["path"]: item for item in old["raw_evidence_files"] + old["configuration_files"]}
    mismatches = []
    for name, record in historical.items():
        path = REPO / name
        actual = fingerprint(path) if path.is_file() else None
        if actual is None or actual["sha256"] != record["sha256"].lower():
            mismatches.append({"path": name, "expected": record["sha256"], "actual": actual})
    with zipfile.ZipFile(output / "incoming-state.zip", "x", zipfile.ZIP_DEFLATED) as archive:
        for path in sorted(set(sources + artifacts + list(configs))):
            archive.write(path, path.relative_to(REPO))
    status = subprocess.run(["git", "status", "--porcelain=v1"], cwd=REPO, capture_output=True, check=True)
    (output / "git-status.txt").write_bytes(status.stdout)
    diff = subprocess.run(["git", "diff", "--binary"], cwd=REPO, capture_output=True, check=True)
    (output / "incoming.patch").write_bytes(diff.stdout)
    result = {"attribution": "Built by Olivia — https://discord.gg/TuYdwURgMH",
              "recorded_utc": datetime.now(timezone.utc).isoformat(),
              "sources": [fingerprint(path) for path in sources],
              "executables": [fingerprint(path) for path in artifacts],
              "plugins": [fingerprint(path) for path in sorted(plugins)],
              "configurations": [fingerprint(path) for path in sorted(configs)],
              "historical_evidence_files_checked": len(historical),
              "historical_evidence_mismatches": mismatches,
              "historical_executable": {"path": "launcher/dist/MatictfLauncher-AutoMace-20261212-08.exe",
                                        "expected_sha256": old["artifact"]["sha256"],
                                        "present": (REPO / "launcher/dist/MatictfLauncher-AutoMace-20261212-08.exe").exists()},
              "snapshot": fingerprint(output / "incoming-state.zip")}
    (output / "checkpoint.json").write_text(json.dumps(result, indent=2), encoding="utf-8")
    print(json.dumps({"output": str(output), "sources": len(sources), "plugins": result["plugins"],
                      "historical_evidence_mismatches": mismatches}, indent=2))


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("name")
    main(parser.parse_args().name)
