"""Built by Olivia — https://discord.gg/TuYdwURgMH
Sequential frozen-client matrices with per-run failures retained and a failing acceptance exit.
"""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import sys

HERE = Path(__file__).parent
REPO = HERE.resolve().parents[2]
ROOT = REPO / 'build/auto-mace-live'


def main(args):
    destination = ROOT / ('repetitions-' + args.stamp + '.json')
    if destination.exists():
        raise RuntimeError('Use a fresh repetition stamp')
    executable = Path(args.exe).resolve()
    identity = hashlib.sha256(executable.read_bytes()).hexdigest()
    outcome = {'attribution': 'Built by Olivia — https://discord.gg/TuYdwURgMH', 'exe': str(executable),
               'exe_sha256': identity, 'repeats': args.repeats, 'runs': [], 'accepted': False}
    for repetition in range(1, args.repeats + 1):
        for mode in args.modes.split(','):
            name = args.stamp + '-' + mode + '-' + str(repetition)
            command = [sys.executable, str(HERE / 'run.py'), '--name', name, '--anticheat', mode,
                       '--exe', str(executable), '--platform-input', '--matched-pose']
            if mode == 'ncp':
                command.append('--recover-movement')
                if args.ncp_model:
                    command += ['--ncp-model', args.ncp_model]
            if args.diagnostic:
                command += ['--baseline-cases', 'vanilla-1,vanilla-strafe,vanilla-correction',
                            '--cases', 'stationary,strafe,jump,pearlcatch-owner,lost-target,correction',
                            '--latency-cases', 'latency-strafe']
            log = ROOT / (name + '.log')
            with log.open('x', encoding='utf8') as transcript:
                launched = subprocess.run(command, cwd=REPO, stdout=transcript, stderr=subprocess.STDOUT)
                directory = ROOT / 'reports' / name
                analyzed = subprocess.run([sys.executable, str(HERE / 'analyze.py'), str(directory)],
                                         cwd=REPO, stdout=transcript, stderr=subprocess.STDOUT)
                if analyzed.returncode == 0:
                    subprocess.run([sys.executable, str(HERE / 'correlate.py'), str(directory)],
                                   cwd=REPO, stdout=transcript, stderr=subprocess.STDOUT)
                    subprocess.run([sys.executable, str(HERE / 'timing-review.py'), str(directory)],
                                   cwd=REPO, stdout=transcript, stderr=subprocess.STDOUT)
            analysis_file = ROOT / 'reports' / name / 'analysis.json'
            analysis = json.loads(analysis_file.read_text()) if analysis_file.exists() else {}
            record = {'name': name, 'runner_exit': launched.returncode, 'analyzer_exit': analyzed.returncode,
                      **{key: analysis.get(key) for key in ('complete', 'functional_pass', 'anticheat_no_flag_pass',
                          'coverage_complete', 'positive_control_pass', 'module_trial_counts', 'unexercised_cases')},
                      'ordinary_console': len(analysis.get('ordinary_flags', [])),
                      'ordinary_passive': len(analysis.get('ordinary_ncp_flags', [])) + len(analysis.get('ordinary_grim_flags', [])),
                      'functions': sum(trial.get('functional_result') == 'PASS' for trial in analysis.get('trials', [])),
                      'cases': len(analysis.get('trials', []))}
            outcome['runs'].append(record)
            outcome['exe_unchanged'] = hashlib.sha256(executable.read_bytes()).hexdigest() == identity
            destination.write_text(json.dumps(outcome, indent=2), encoding='utf8')
            print(json.dumps(record), flush=True)
            if not outcome['exe_unchanged']:
                raise RuntimeError('Executable changed during verification')
            if args.stop_on_failure and not analysis.get('executed_cases_functional_pass'):
                return 1
    outcome['accepted'] = bool(outcome['runs']) and all(
        all(run.get(key) for key in ('complete', 'functional_pass', 'anticheat_no_flag_pass',
                                    'coverage_complete', 'positive_control_pass')) for run in outcome['runs'])
    destination.write_text(json.dumps(outcome, indent=2), encoding='utf8')
    return 0 if outcome['accepted'] else 1


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--stamp', required=True)
    parser.add_argument('--exe', required=True)
    parser.add_argument('--repeats', type=int, default=3, choices=range(1, 11))
    parser.add_argument('--modes', default='grim,ncp')
    parser.add_argument('--ncp-model')
    parser.add_argument('--diagnostic', action='store_true')
    parser.add_argument('--stop-on-failure', action='store_true')
    sys.exit(main(parser.parse_args()))
