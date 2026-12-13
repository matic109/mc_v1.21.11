"""Built by Olivia — https://discord.gg/TuYdwURgMH
Package the measured executable, reports and reproduction inputs without game worlds.
"""
import argparse
from datetime import datetime, timezone
import hashlib
import json
import pathlib
import zipfile

REPO = pathlib.Path(__file__).resolve().parents[3]
ROOT = REPO / 'build/auto-mace-live'


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def main(args):
    report = REPO / args.report
    evidence = json.loads((report / 'evidence.json').read_text(encoding='utf8'))
    executable = pathlib.Path(evidence['artifact']['path'])
    if digest(executable) != evidence['artifact']['sha256']:
        raise RuntimeError('The measured executable changed')
    output = REPO / args.output
    if output.exists():
        raise RuntimeError('Use a fresh archive path; retained packages are never replaced')
    files = {executable, REPO / 'details.md'}
    for summary_file in (ROOT / 'reports').glob('*/summary.json'):
        summary = json.loads(summary_file.read_text(encoding='utf-8-sig'))
        path = pathlib.Path(summary.get('exe', ''))
        if path.is_file() and path.is_relative_to(REPO) and digest(path) == summary.get('exe_sha256'):
            files.add(path.resolve())
    for artifact in evidence['payload_manifest']['embedded_artifacts']:
        path = REPO / artifact['path']
        if digest(path) != artifact['sha256']:
            raise RuntimeError('Built embedded artifact changed: ' + artifact['path'])
        files.add(path.resolve())
    for directory in [report, ROOT / 'reports', ROOT / 'official-metadata', REPO / 'src/main',
                      REPO / 'configs', REPO / 'tools/auto-mace-check', REPO / 'tools/pearl-catch-check',
                      REPO / 'launcher/agent', REPO / 'launcher/runtime', REPO / 'launcher/runtime-check']:
        for path in directory.rglob('*'):
            relative = path.relative_to(directory)
            if path.is_file() and not any(part in ['game', '__pycache__'] for part in relative.parts):
                files.add(path.resolve())
    for path in ROOT.iterdir():
        if path.is_file() and path.suffix in ['.json', '.md', '.log', '.txt']:
            files.add(path.resolve())
        elif path.is_dir() and path.name.startswith(('regression-', 'ownership-', 'report-', 'followup-', 'investigation-', 'checkpoint-', 'controls-')):
            files.update(child.resolve() for child in path.rglob('*') if child.is_file())
    for path in (REPO / 'launcher').iterdir():
        if path.is_file():
            files.add(path)
    for filename in ['README.md', 'build.gradle', 'settings.gradle', 'gradle.properties', 'gradlew', 'gradlew.bat']:
        path = REPO / filename
        if path.exists():
            files.add(path)
    files.update(path for path in (REPO / 'gradle/wrapper').rglob('*') if path.is_file())
    records = [{'path': path.relative_to(REPO).as_posix(), 'sha256': digest(path), 'bytes': path.stat().st_size}
               for path in sorted(files)]
    manifest = {'recorded_utc': datetime.now(timezone.utc).isoformat(),
                'attribution': 'Built by Olivia — https://discord.gg/TuYdwURgMH',
                'selected_report': report.relative_to(REPO).as_posix(),
                'artifact': evidence['artifact'], 'files': records,
                'limitations': 'No verified bypass. Game worlds, game caches and downloaded official server/plugin JARs '
                               'are excluded; pinned URLs, hashes, configurations, test inputs and raw reports are retained.'}
    output.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(output, 'x', compression=zipfile.ZIP_DEFLATED, compresslevel=6) as archive:
        archive.writestr('MANIFEST.json', json.dumps(manifest, indent=2))
        archive.writestr('README.txt', 'Built by Olivia — https://discord.gg/TuYdwURgMH\n\n'
                         + 'Selected report: ' + manifest['selected_report'] + '/report.md\n'
                         + 'The selected report records actual failures and incomplete coverage. No bypass is verified.\n'
                         + 'MANIFEST.json identifies every packaged file by SHA-256.\n')
        for path, record in zip(sorted(files), records):
            archive.write(path, record['path'])
    with zipfile.ZipFile(output) as archive:
        if archive.testzip() is not None:
            raise RuntimeError('Archive CRC validation failed')
        for record in records:
            if hashlib.sha256(archive.read(record['path'])).hexdigest() != record['sha256']:
                raise RuntimeError('Packaged bytes differ: ' + record['path'])
    receipt = {'path': output.relative_to(REPO).as_posix(), 'sha256': digest(output),
               'bytes': output.stat().st_size, 'files_verified': len(records), 'report': manifest['selected_report']}
    receipt_path = output.with_suffix(output.suffix + '.json')
    if receipt_path.exists():
        raise RuntimeError('Package receipt already exists')
    receipt_path.write_text(json.dumps(receipt, indent=2), encoding='utf8')
    print(json.dumps(receipt, indent=2))


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--report', required=True, help='Consolidated report directory relative to the repository')
    parser.add_argument('--output', required=True, help='Fresh ZIP path relative to the repository')
    main(parser.parse_args())
