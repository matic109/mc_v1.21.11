"""Built by Olivia — https://discord.gg/TuYdwURgMH
Consolidate retained observations without converting incomplete runs into passes.
"""
import argparse
from collections import Counter
from datetime import datetime, timezone
import hashlib
import json
import pathlib
import re
from analyze import positive_control_log, positive_control_ncp, positive_control_grim

REPO = pathlib.Path(__file__).resolve().parents[3]
ROOT = REPO / 'build/auto-mace-live'


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def regression(path):
    lines = (path / 'checks.txt').read_text().splitlines()
    measurements = [line for line in lines if line.startswith('MEASURE: ') and 'health=' in line]
    alignment = [tuple(map(int, match.groups())) for line in measurements
                 if (match := re.search(r'attackReceiptAligned=(\d+)/(\d+)', line))]
    return {'path': str(path.relative_to(REPO)), 'result': (path / 'result.txt').read_text().strip(),
            'assertions_passed': sum(line.startswith('PASS: ') for line in lines),
            'failures': [line for line in lines if line.startswith('FAIL: ')],
            'measured_scenarios': len(measurements) or len(list(path.glob('*-packets.tsv'))),
            'attack_receipt_aligned': sum(value[0] for value in alignment),
            'attack_receipt_total': sum(value[1] for value in alignment),
            'stale_fall_correction_asserted': any('stale vanilla fall distance' in line for line in lines)}


def category(window):
    if window.startswith('positive-control'):
        return 'positive control'
    for prefix, label in [('baseline-', 'baseline'), ('active-', 'module'), ('setup-', 'setup'), ('cleanup-', 'cleanup')]:
        if window.startswith(prefix):
            return label
    return 'startup / boundary'


def main(args):
    verification = json.loads((ROOT / f'verification-{args.stamp}.json').read_text(encoding='utf-8-sig'))
    identity = verification['executable']
    exe = pathlib.Path(identity['path'])
    if digest(exe) != identity['sha256'].lower():
        raise RuntimeError('The executable changed after verification')
    destination = ROOT / (args.output_name or f'report-{args.stamp}')
    destination.mkdir(exist_ok=False)
    matrices = []
    config_hashes = []
    raw_evidence = []
    for name in args.runs:
        directory = ROOT / 'reports' / name
        matrix = json.loads((directory / 'analysis.json').read_text())
        matrix['report_path'] = str(directory.relative_to(REPO))
        matrix['flag_categories'] = dict(Counter(category(flag['window']) for flag in matrix['flags_all_windows']))
        matrix['ncp_flag_categories'] = dict(Counter(category(flag['window']) for flag in matrix['ncp_flags_all_windows']))
        matrix['log_check_counts'] = dict(Counter(match.group(1) for flag in matrix['flags_all_windows']
                                                if (match := re.search(r'failed ([\w.-]+)', flag['line']))))
        matrix['ncp_check_counts'] = dict(Counter(match.group(1) for flag in matrix['ncp_flags_all_windows']
                                                 if (match := re.search(r'check=([\w.-]+)', flag['details']))))
        matrix['case_result_counts'] = dict(Counter(trial['functional_result'] for trial in matrix['trials']))
        matrix['ordinary_flag_check_counts'] = dict(Counter(match.group(1) for flag in matrix['flags_all_windows']
                if not positive_control_log(flag) and (match := re.search(r'failed ([\w.-]+)', flag['line']))))
        matrix['ordinary_ncp_check_counts'] = dict(Counter(match.group(1) for flag in matrix['ncp_flags_all_windows']
                if not positive_control_ncp(flag) and (match := re.search(r'check=([\w.-]+)', flag['details']))))
        matrix['functional_failure_cases'] = [{key: trial.get(key) for key in [
                'name', 'baseline', 'functional_result', 'server_pre_attack', 'server_damage',
                'client_sequence', 'ownership_observed', 'target_movement_observed', 'interruption_observed',
                'stall_exercised', 'reduced_tps_observed', 'attacker_end', 'target_end']}
                for trial in matrix['trials'] if trial['functional_result'] != 'PASS']
        reconnect_file = directory / 'reconnections.jsonl'
        matrix['reconnections'] = [json.loads(line) for line in reconnect_file.read_text().splitlines() if line.strip()] if reconnect_file.exists() else []
        matrix['packet_sequence_totals'] = {
            'outgoing_attacks': sum(trial['client_sequence']['outgoing_attacks'] for trial in matrix['trials']),
            'server_pre_attacks': sum(trial['attacks'] for trial in matrix['trials']),
            'aligned_pre_attacks': sum(trial['aligned_attacks'] for trial in matrix['trials']),
            'attacks_after_movement': sum(trial['client_sequence'].get('attacks_after_movement', 0) for trial in matrix['trials']),
            'slots_after_attack': sum(trial['client_sequence']['slots_after_attack'] for trial in matrix['trials']),
            'max_attacks_per_wire_tick': max((trial['client_sequence']['max_attacks_per_wire_tick'] for trial in matrix['trials']), default=0)}
        if matrix['exe_sha256'] != identity['sha256'].lower() or not matrix['exe_unchanged']:
            raise RuntimeError('Matrix executable identity does not match the final executable: ' + name)
        matrices.append(matrix)
        for path in directory.rglob('*'):
            if path.is_file() and 'game' not in path.relative_to(directory).parts and 'drivers' not in path.relative_to(directory).parts:
                if path.suffix in ['.json', '.jsonl', '.tsv', '.txt', '.log', '.properties', '.yml', '.yaml']:
                    raw_evidence.append({'path': str(path.relative_to(REPO)), 'sha256': digest(path), 'size': path.stat().st_size})
        for path in (directory / 'server').rglob('*'):
            if path.is_file() and path.suffix in ['.yml', '.yaml', '.json', '.properties']:
                config_hashes.append({'path': str(path.relative_to(REPO)), 'sha256': digest(path), 'size': path.stat().st_size})
    checks = [regression(ROOT / f'regression-{args.stamp}'), regression(ROOT / f'ownership-{args.stamp}')]
    payload_manifest = ROOT / f'payload-{args.stamp}.json'
    payload = json.loads(payload_manifest.read_text(encoding='utf-8-sig'))
    result = {'recorded_utc': datetime.now(timezone.utc).isoformat(), 'verification': verification,
               'regressions': checks, 'matrices': matrices, 'configuration_files': config_hashes,
               'raw_evidence_files': raw_evidence,
               'payload_manifest': {'path': str(payload_manifest.relative_to(REPO)), 'sha256': digest(payload_manifest),
                                    'build_marker': payload['buildMarker'], 'production_classes': len(payload['classes']),
                                    'embedded_artifacts': payload['artifacts']},
              'artifact': {**identity, 'sha256': digest(exe), 'size': exe.stat().st_size},
               'previous_exe_unchanged': (digest(REPO / 'launcher/dist/MatictfLauncher.exe') ==
                '00a5561320f2b6cdeb8126b736b5358699c137c4a0613aa6e9559e416ba963ad')
                    if (REPO / 'launcher/dist/MatictfLauncher.exe').exists() else None,
                'frozen_candidate_unchanged': (digest(REPO / 'launcher/dist/MatictfLauncher-AutoMace-20261211-12.exe') ==
                'faee3b60ffd0a5e19861fbb35ac5653c7de19cbb0fd958bea8d6e1765a9bea97')
                    if (REPO / 'launcher/dist/MatictfLauncher-AutoMace-20261211-12.exe').exists() else None,
               'all_functional_checks_pass': {matrix['anticheat'] for matrix in matrices} == {'grim', 'ncp'}
               and all(check['result'] == 'PASS' for check in checks)
              and all(matrix['functional_pass'] for matrix in matrices),
              'anticheat_no_flag_pass': {matrix['anticheat'] for matrix in matrices} == {'grim', 'ncp'}
               and all(matrix['anticheat_no_flag_pass'] and matrix.get('full_matrix', True) for matrix in matrices),
              'human_manual_baseline_completed': False}
    result['combat_and_no_flag_criteria_pass'] = result['all_functional_checks_pass'] and result['anticheat_no_flag_pass']
    result['selected_matrices_complete'] = all(matrix['complete'] and matrix.get('full_matrix') for matrix in matrices)
    result['selected_coverage_complete'] = all(matrix.get('coverage_complete', False) for matrix in matrices)
    result['selected_positive_controls_pass'] = all(matrix['positive_control_pass'] for matrix in matrices)
    result['source_mismatches'] = [record['path'] for record in payload['sources']
                                  if not (REPO / record['path']).exists()
                                  or digest(REPO / record['path']) != record['sha256'].lower()]
    result['source_identity_pass'] = not result['source_mismatches']
    result['combat_and_no_flag_criteria_pass'] &= (result['source_identity_pass'] and result['selected_coverage_complete']
                                                  and result['selected_positive_controls_pass']
                                                  and verification.get('complete', False)
                                                  and not verification.get('configurationChanges', []))
    result['status'] = 'PASS' if result['combat_and_no_flag_criteria_pass'] else 'FAILED'
    result['other_anticheats'] = {'status': 'UNTESTED', 'reason': 'No additional local anticheat artifacts installed.'}
    reproduction_modes = {matrix['anticheat']: matrix.get('drop_mode', 'teleport') for matrix in matrices}
    ncp_recovery = ' --recover-movement' if any(matrix['anticheat'] == 'ncp'
                    and matrix.get('recover_movement') for matrix in matrices) else ''
    platform_inputs = {matrix['anticheat']: (' --platform-input' if matrix.get('platform_input') else '')
                      + (' --matched-pose' if matrix.get('matched_pose') else '')
                       for matrix in matrices}
    mace_source = REPO / 'src/main/java/dev/mccheat/AutoMaceModule.java'
    result['latency_projection_source_verified'] = (
        any(source['path'].replace('\\', '/') == 'src/main/java/dev/mccheat/AutoMaceModule.java'
            and source['sha256'].lower() == digest(mace_source) for source in payload['sources'])
        and 'private static double targetLatencyTicks' in mace_source.read_text())
    result['supplemental_reviews'] = []
    for filename in ['latency-strafe-review-20261211-06.json', 'attachment-and-control-review-20261211-06.json',
                     'harness-followup-20261211-08.json', 'production-source-check-20261211-07.json',
                     'artifact-configuration-review-20261211-08.json', 'harness-followup-20261211-09.json',
                     'final-artifact-verification-20261211-10.json']:
        path = ROOT / filename
        if path.exists():
            result['supplemental_reviews'].append({'path': str(path.relative_to(REPO)), 'sha256': digest(path),
                                                    'record': json.loads(path.read_text(encoding='utf-8-sig'))})
    result['other_retained_attempts'] = []
    for summary_file in sorted((ROOT / 'reports').glob('*/summary.json')):
        if summary_file.parent.name in args.runs:
            continue
        attempt = json.loads(summary_file.read_text(encoding='utf-8-sig'))
        prior_analysis_file = summary_file.parent / 'analysis.json'
        prior_analysis = json.loads(prior_analysis_file.read_text(encoding='utf-8-sig')) if prior_analysis_file.exists() else {}
        prior_flags = prior_analysis.get('flags_all_windows', [])
        prior_ncp = prior_analysis.get('ncp_flags_all_windows', [])
        result['other_retained_attempts'].append({'path': str(summary_file.parent.relative_to(REPO)),
                                                  'complete': attempt.get('complete', False),
                                                  'trials': len(attempt.get('trials', [])),
                                                  'blocker': attempt.get('blocker'), 'exe_sha256': attempt.get('exe_sha256'),
                                                  'positive_control_pass': prior_analysis.get('positive_control_pass', False),
                                                  'functional_pass': prior_analysis.get('functional_pass', False),
                                                  'log_flag_lines': len(prior_flags), 'ncp_hook_failures': len(prior_ncp),
                                                  'flag_categories': dict(Counter(category(flag['window']) for flag in prior_flags)),
                                                  'ncp_flag_categories': dict(Counter(category(flag['window']) for flag in prior_ncp))})
    (destination / 'evidence.json').write_text(json.dumps(result, indent=2), encoding='utf8')
    lines = ['Built by Olivia — https://discord.gg/TuYdwURgMH', '', '# AutoMace local anticheat report', '',
             f"Recorded: {result['recorded_utc']}", '',
             f"All functional checks pass: **{result['all_functional_checks_pass']}**. "
             f"Two-anticheat no-flag criterion passes: **{result['anticheat_no_flag_pass']}**. "
             f"Combined combat and no-flag criteria pass: **{result['combat_and_no_flag_criteria_pass']}**.", '',
             'These are measurements on dedicated loopback servers with two connected vanilla clients and the production EXE. '
             'They do not establish universal undetectability. A case that never attacked cannot establish successful combat.', '',
             '## Rebuilt executable', '', f"- Path: `{exe.relative_to(REPO)}`",
             f"- Size: {exe.stat().st_size:,} bytes", f"- SHA-256: `{digest(exe)}`",
              f"- Build file timestamp (UTC): `{identity['modifiedUtc']}`",
              f"- Payload build marker: `{payload['buildMarker'].split('build=')[1].strip()}`",
              f"- Verified production classes: {len(payload['classes'])}",
               f"- Historical default EXE preservation check: `{result['previous_exe_unchanged']}` "
               '(null means absent at task entry; see checkpoint for the actual incoming distribution).', '',
              f"Payload manifest: `{payload_manifest.relative_to(REPO)}`. Recorded official artifact URLs and installed "
              'hashes appear with each matrix. `evidence.json` contains complete configuration fingerprints and raw-evidence hashes.', '',
              'The payload manifest compares embedded JARs and production classes with the built output. '
              'The same executable hash must appear in every matrix. Its bytes remain frozen after testing.', '',
              f"Selected matrices completed: **{result['selected_matrices_complete']}**. "
              f"Required trigger coverage complete: **{result['selected_coverage_complete']}**. "
              f"Selected positive controls detected: **{result['selected_positive_controls_pass']}**. "
              f"Original build pipeline completed: **{verification['complete']}**. "
              'The original verification JSON remains preserved; later harness recovery and selected runs are recorded separately.', '',
               '## Production changes', '',
               '- Establish target motion from received positions; ignore stale remote knockback on acquisition.',
               '- Pair adjacent movement batches in the same direction to reduce one/three-tick batching errors; '
               'discard the previous direction on reversal and stale/teleport history.',
               '- Select the aiming point for the next ordinary movement, anticipating an entity update when due. '
               'Attack validation still requires the actual received and projected strict hitboxes, dispatched pose, '
               'ordinary reach, visibility, cooldown, delay, valid descent and exclusive shared-action ownership.', '',
              '## Functional regression', '', '| Suite | Result | Passed assertions | Measured scenarios | Attack receipt alignment |',
             '| --- | --- | ---: | ---: | --- |']
    for check in checks:
        lines.append(f"| `{check['path']}` | {check['result']} | {check['assertions_passed']} | {check['measured_scenarios']} | "
                     f"{check['attack_receipt_aligned']}/{check['attack_receipt_total']} |")
    lines += ['', 'The integrated AutoMace suite uses simulated shield targets. Dedicated-server shield results below use a real connected target. '
              'The ownership suite contains five affected PearlCatch cases; it is not a new full PearlCatch run.', '',
              '## Dedicated-server results', '',
              'Paper 1.21.11-132; official Grim 2.3.75-2168f82 (alpha), or Updated-NoCheatPlus build 294 with ProtocolLib-Spigot. '
              'Exact URLs, installed hashes, source hashes and complete configurations are retained in each report and in `evidence.json`. '
               'Anticheat code and enforcement thresholds are unchanged. Grim verbose console reporting and passive '
               'API flag observation are enabled. Other anticheats: **UNTESTED** (no additional local artifacts found).', '',
               '| Run | Flagged module trials / total | Module passive flag events | Ordinary console lines (all windows) | Ordinary passive events (all windows) | Module function | All function | Control |',
               '| --- | ---: | ---: | ---: | ---: | --- | --- | --- |']
    for matrix in matrices:
        modules = [trial for trial in matrix['trials'] if not trial['baseline']]
        flagged = sum(bool(trial['flags'] or trial['ncp_flags'] or trial.get('grim_flags')) for trial in modules)
        module_events = sum(len(trial['ncp_flags']) + len(trial.get('grim_flags', [])) for trial in modules)
        ordinary_events = len(matrix.get('ordinary_ncp_flags', [])) + len(matrix.get('ordinary_grim_flags', []))
        passed = sum(trial['functional_result'] == 'PASS' for trial in modules)
        all_passed = sum(trial['functional_result'] == 'PASS' for trial in matrix['trials'])
        lines.append(f"| `{pathlib.Path(matrix['report_path']).name}` | {flagged}/{len(modules)} | {module_events} | "
                     f"{len(matrix['ordinary_flags'])} | {ordinary_events} | {passed}/{len(modules)} | "
                     f"{all_passed}/{len(matrix['trials'])} | {'PASS' if matrix['positive_control_pass'] else 'FAIL'} |")
    lines.append('')
    for matrix in matrices:
        lines += [f"### {matrix['anticheat']}: `{matrix['report_path']}`", '',
                  f"- Matrix completed: `{matrix['complete']}`; functional pass: `{matrix['functional_pass']}`; "
                  f"no-flag pass: `{matrix['anticheat_no_flag_pass']}`.",
                  f"- Positive control detected: `{matrix['positive_control_pass']}`. "
                  f"Observed clients: `{', '.join(matrix['observed_clients'])}`.",
                   f"- Completed cases: {len(matrix['trials'])}/25. Missing: `{', '.join(matrix.get('missing_cases', [])) or 'none'}`.",
                   f"- Trigger coverage complete: `{matrix.get('coverage_complete', False)}`. "
                   f"Not exercised: `{', '.join(matrix.get('unexercised_cases', [])) or 'none'}`.",
                   f"- Functional results: `{json.dumps(matrix['case_result_counts'], sort_keys=True)}`. "
                    f"Reconnect recoveries: {len(matrix['reconnections'])}.",
                    f"- Drop fixture: `{matrix.get('drop_mode', 'teleport')}`. "
                    'Supported drops remove a grounded platform; teleport mode reproduces the historical airborne launch.',
                    f"- Real grounded input before support removal: `{matrix.get('platform_input', False)}`. "
                    'This recorded fixture can change the attacker position before the fall.',
                   f"- Recovery after a recorded movement failure: `{matrix.get('recover_movement', False)}`. "
                   'Any reconnection is recorded; previous violations and failed cases remain failures.',
                   f"- Packet sequence totals: `{json.dumps(matrix['packet_sequence_totals'], sort_keys=True)}`.",
                  f"- Log flag lines by window: `{json.dumps(matrix['flag_categories'], sort_keys=True)}`.",
                  f"- NCP observer failures by window: `{json.dumps(matrix['ncp_flag_categories'], sort_keys=True)}`.",
                  f"- Log checks: `{json.dumps(matrix['log_check_counts'], sort_keys=True)}`.",
                   f"- NCP checks: `{json.dumps(matrix['ncp_check_counts'], sort_keys=True)}`."]
        lines += [f"- Ordinary log checks: `{json.dumps(matrix['ordinary_flag_check_counts'], sort_keys=True)}`. "
                  f"Ordinary NCP checks: `{json.dumps(matrix['ordinary_ncp_check_counts'], sort_keys=True)}`."]
        for player, player_flags in matrix.get('log_flags_by_player', {}).items():
            lines.append(f"- {player} log flag lines: {len(player_flags)}.")
        lines += ['', '| Installed official artifact | SHA-256 | Bytes |', '| --- | --- | ---: |']
        for artifact in matrix.get('installed_artifacts', []):
            lines.append(f"| `{artifact['path']}` | `{artifact['sha256']}` | {artifact['size']:,} |")
        if matrix.get('blocker'):
            lines.append('- Blocker: ' + matrix['blocker'].replace('\n', ' '))
        lines += ['', '| Case | Server attacks | Aligned / visible | Function | Flags: log / passive hook |',
                  '| --- | ---: | --- | --- | --- |']
        for trial in matrix['trials']:
            lines.append(f"| {trial['name']} | {trial['attacks']} | {trial['aligned_attacks']} / {trial['visible_attacks']} | "
                          f"{trial['functional_result']} | {len(trial['flags'])} / {len(trial['ncp_flags']) + len(trial.get('grim_flags', []))} |")
        lines += ['', 'Server tick timing by window, client tick gaps, actual relay delays, outgoing attack/swing/slot sequences, '
                   'server attack and damage events, cancelled events, ownership observations and all flag lines are in `analysis.json`.', '']
    lines += ['## Failure review', '',
              'A strict ray result compares the server eye and dispatched look with the target hitbox at the actual '
              '`PRE_ATTACK` event. Accepted damage and a lack of anticheat flags do not turn a failed ray check into a pass. '
              'The visible field requires a ray intersection and an unobstructed block trace; a ray miss also reports visible=false.', '']
    for matrix in matrices:
        for trial in matrix['trials']:
            if trial['functional_result'] == 'PASS':
                continue
            lines.append(f"- {matrix['anticheat']} / {trial['name']}: {trial['functional_result']}; "
                         f"client attacks {trial['client_sequence']['outgoing_attacks']}, server pre-attacks {trial['attacks']}, "
                         f"aligned {trial['aligned_attacks']}, accepted positive-damage events {trial['accepted_damage_events']}. "
                         f"Attacker connected at cleanup: {trial.get('attacker_end', {}).get('connected', False)}.")
    latency_review = ROOT / 'latency-strafe-review-20261211-06.json'
    if latency_review.exists() and 'final-grim-20261211-06' in args.runs:
        lines += ['', 'In the retained Grim latency-strafe failure, the client last received target x=-0.5769 while the server '
                  'target center was approximately x=0.6733 at attack processing, 107.6 ms after client dispatch. '
                  'The server accepted damage, but the current-hitbox ray missed. The observation is retained in '
                  '`build/auto-mace-live/latency-strafe-review-20261211-06.json`. This latency/movement combination remains unsupported.']
    lines += ['', 'Flag window labels and observed tick gaps do not establish causation. Baseline flags, setup flags, '
              'cleanup flags, setbacks and kicks remain failures of their measured criteria. A recovered connection permits '
              'later cases to run and does not erase the interrupted case.', '']
    if 'final-ncp-20261211-09' in args.runs:
        lines += ['In the final NCP run, `MOVING_SURVIVALFLY` began in the scripted vanilla strafe baseline and '
                  'continued through later trials. The recorded ordinary failures total 743 hook events and 19 console '
                  'lines. Module windows contain 525 hook events; those counts do not establish that AutoMace caused '
                  'the underlying movement problem. No module attack reached a successful pre-attack/damage event. '
                  'Obstruction, outside-reach and PearlCatch cancellation checks lack qualifying descent and remain '
                  'incomplete, alongside missing interruption and SilentAim ownership triggers. This setup does not '
                  'establish working AutoMace combat compatibility with NCP.', '']
    lines += ['## Other retained attempts', '', '| Path | Completed | Trials | Flags: log / NCP hook | Blocker |', '| --- | --- | ---: | --- | --- |']
    for attempt in result['other_retained_attempts']:
        lines.append(f"| `{attempt['path']}` | {attempt['complete']} | {attempt['trials']} | "
                     f"{attempt['log_flag_lines']} / {attempt['ncp_hook_failures']} | "
                     + str(attempt['blocker'] or 'See raw report').replace('\n', ' ').replace('|', '/') + ' |')
    lines += ['', '## Scope and limitations', '',
              '- Baselines use scripted vanilla KeyBinding input. No human manual baseline was completed.',
               '- The latency profile requests 50 ms one way with deterministic ±15 ms variation per TCP read chunk. '
               'Actual delays are measured; this is not an IP-level WAN model. The relay reads independently of delayed '
               'writes and preserves stream order with absolute release deadlines.',
              '- Reduced TPS requests 10 TPS. Tick gaps and stalls are observations; they do not establish the cause of a flag.',
               '- Setup, cleanup, startup and boundary flags remain reported. Only the injected attacker rotation violation '
               'is isolated as a positive control; ordinary checks inside its window remain ordinary failures.',
               '- A missing shield opener, ownership interval or interruption trigger is incomplete coverage, not a successful cancellation.',
               '- Matrix completion means every scheduled case was processed. It is separate from required trigger coverage and successful combat.',
               '- Paid/private anticheats, other configurations, remote networks, human play and long sessions remain untested.', '',
               '## Reproduction', '', '```powershell',
               f"$exe = (Resolve-Path '{exe.relative_to(REPO).as_posix()}').Path",
                'python tools/auto-mace-check/live/run.py --name fresh-grim --anticheat grim --exe $exe '
                 + '--drop-mode ' + reproduction_modes.get('grim', 'supported') + platform_inputs.get('grim', ''),
               'python tools/auto-mace-check/live/analyze.py build/auto-mace-live/reports/fresh-grim',
                'python tools/auto-mace-check/live/run.py --name fresh-ncp --anticheat ncp --exe $exe '
                + '--drop-mode ' + reproduction_modes.get('ncp', 'supported') + ncp_recovery + platform_inputs.get('ncp', ''),
               'python tools/auto-mace-check/live/analyze.py build/auto-mace-live/reports/fresh-ncp',
               '```', '', 'To rebuild under a new artifact name and rerun all checks:', '', '```powershell',
               'python tools/auto-mace-check/live/prepare.py',
                './tools/auto-mace-check/live/verify-final.ps1 -Stamp <fresh-stamp> -Repeats 2'
                + (' -PlatformInput' if verification.get('platformInput') else '')
                + (' -MatchedPose' if verification.get('matchedPose') else ''),
              'python tools/auto-mace-check/live/report.py --stamp <fresh-stamp> --runs final-grim-<fresh-stamp> final-ncp-<fresh-stamp>',
               '```', '', 'Use fresh paths and keep production/test inputs unchanged during verification. '
               'Reproduction expects Java 21, the logged-in desktop, the existing accepted local server EULA, '
               'and the official game/Gradle dependencies described in the harness README. '
               'See `tools/auto-mace-check/live/README.md` for individual reproduction commands. '
              'All failed attempts and historical PearlCatch reports remain retained.']
    (destination / 'report.md').write_text('\n'.join(lines) + '\n', encoding='utf8')
    print(destination / 'report.md')


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--stamp', required=True)
    parser.add_argument('--runs', nargs='+', required=True)
    parser.add_argument('--output-name')
    main(parser.parse_args())
