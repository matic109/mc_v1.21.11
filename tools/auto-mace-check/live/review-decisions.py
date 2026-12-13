"""Built by Olivia — https://discord.gg/TuYdwURgMH
Summarize actual withheld attacks and the difference between prepared and dispatched rays.
"""
import argparse
from collections import Counter
import json
from pathlib import Path


def main(directory):
    root = Path(directory)
    destination = root / 'decision-review.json'
    if destination.exists():
        raise RuntimeError('Preserve existing decision review')
    analysis = json.loads((root / 'analysis.json').read_text())
    file = root / 'attacker/opportunities.jsonl'
    rows = [json.loads(line) for line in file.read_text().splitlines()] if file.exists() else []
    trials = []
    for trial in analysis['trials']:
        if trial['baseline']:
            continue
        selected = [row for row in rows if str(row.get('revision', '')).isdigit()
                    and int(trial['active_revision']) <= int(row['revision']) < int(trial['cleanup_revision'])]
        qualified = [row for row in selected if row.get('canSmash') and not row.get('maceHit')]
        trials.append({'name': trial['name'], 'functional_result': trial['functional_result'],
                       'qualified_decisions': len(qualified),
                       'qualified_reasons': dict(Counter(row.get('decision', 'HISTORICAL_NO_REASON') for row in qualified)),
                       'received_hits': sum(row.get('receivedRay', False) for row in qualified),
                       'projected_hits': sum(row.get('projectedRay', False) for row in qualified),
                       'strict_dual_hits': sum(row.get('receivedRay', False) and row.get('projectedRay', False) for row in qualified),
                       'attacks': trial['attacks'], 'aligned_attacks': trial['aligned_attacks'],
                       'decisions': qualified if trial['functional_result'] != 'PASS' else []})
    result = {'attribution': 'Built by Olivia — https://discord.gg/TuYdwURgMH',
              'limit': 'Read-only observations at the production decision boundary; future target positions never validate an earlier attack.',
              'trials': trials}
    destination.write_text(json.dumps(result, indent=2), encoding='utf8')
    print(json.dumps([{key: value for key, value in trial.items() if key != 'decisions'} for trial in trials], indent=2))


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('directory')
    main(parser.parse_args().directory)
