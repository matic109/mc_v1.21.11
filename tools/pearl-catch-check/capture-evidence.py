"""Built by Olivia — https://discord.gg/TuYdwURgMH

Freeze a source/artifact/configuration identity without replacing older evidence.
"""
import argparse
import hashlib
import json
from pathlib import Path
import platform
import subprocess
import zipfile
from datetime import datetime, timezone


def sha256(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def capture(repo, destination):
    destination.mkdir(parents=True, exist_ok=False)
    inputs = set()
    for directory in ("src", "launcher/agent", "launcher/runtime", "launcher/runtime-check",
                      "tools/pearl-catch-check", "tools/auto-mace-check"):
        inputs.update(path for path in (repo / directory).rglob("*")
                      if path.is_file() and "__pycache__" not in path.parts and path.suffix != ".pyc")
    for name in ("build.gradle", "gradle.properties", "settings.gradle", "gradlew.bat"):
        if (repo / name).is_file():
            inputs.add(repo / name)
    inputs.update(path for path in (repo / "launcher").iterdir()
                  if path.is_file() and path.suffix in (".cpp", ".hpp", ".ps1", ".gradle", ".manifest"))
    server = repo / "build/pearl-anticheat-check/server"
    configurations = set(path for path in server.rglob("*") if path.is_file()
                         and path.suffix in (".yml", ".properties", ".json", ".txt")
                         and not any(part in ("cache", "libraries", "logs", "pearlcheck") for part in path.relative_to(server).parts))
    artifacts = [repo / name for name in (
        "launcher/dist/MatictfLauncher.exe", "build/libs/matictf_client.jar",
        "build/injection/matictf_runtime.jar", "build/injection/matictf_attach_agent.jar",
        "build/pearl-anticheat-check/downloads/paper-1.21.11-132.jar",
        "build/pearl-anticheat-check/server/plugins/grimac.jar")]
    artifacts.extend((repo / "launcher/dist").glob("PearlCatch-*-20261212.exe"))

    def entries(paths):
        return [{"path": path.relative_to(repo).as_posix(), "size": path.stat().st_size,
                 "sha256": sha256(path)} for path in sorted(paths) if path.is_file()]

    source_entries = entries(inputs)
    manifest = {"attribution": "Built by Olivia — https://discord.gg/TuYdwURgMH",
                "recorded_utc": datetime.now(timezone.utc).isoformat(),
                "platform": platform.platform(),
                "git_head": subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=repo, text=True).strip(),
                "sources": source_entries,
                "source_tree_sha256": hashlib.sha256(json.dumps(source_entries, sort_keys=True).encode()).hexdigest(),
                "artifacts": entries(artifacts), "server_configuration": entries(configurations)}
    for name, arguments in (("workspace.diff", ["git", "diff", "--binary"]),
                            ("workspace-status.txt", ["git", "status", "--short"])):
        (destination / name).write_bytes(subprocess.check_output(arguments, cwd=repo))
    with zipfile.ZipFile(destination / "inputs.zip", "w", zipfile.ZIP_DEFLATED) as archive:
        for path in sorted(inputs | configurations):
            archive.write(path, path.relative_to(repo).as_posix())
    with zipfile.ZipFile(destination / "artifacts.zip", "w", zipfile.ZIP_STORED) as archive:
        for path in artifacts:
            if path.is_file():
                archive.write(path, path.relative_to(repo).as_posix())
    (destination / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"path": str(destination), "source_tree_sha256": manifest["source_tree_sha256"],
                      "artifacts": manifest["artifacts"]}, indent=2))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    capture(Path(__file__).resolve().parents[2], args.output.resolve())
