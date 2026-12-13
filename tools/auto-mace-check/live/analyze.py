"""Built by Olivia — https://discord.gg/TuYdwURgMH
Keep functional outcomes, flags and positive control separate.
"""
import csv
import hashlib
import json
import pathlib
import re
import shutil
import statistics
import sys

REQUIRED_CASES = {
    'vanilla-0', 'vanilla-1', 'vanilla-shield', 'vanilla-strafe', 'vanilla-stall', 'vanilla-low-tps', 'vanilla-correction',
    'stationary', 'strafe', 'jump', 'falling-target', 'shield', 'obstruction', 'outside-reach', 'reach-inside',
    'lost-target', 'correction', 'silent-ownership', 'pearlcatch-owner', 'client-stall', 'reduced-tps',
    'latency-vanilla', 'latency-stationary', 'latency-strafe', 'latency-shield'}


def positive_control_log(flag):
    return (flag['window'].startswith('positive-control') and 'Maceattacker' in flag['line']
            and re.search(r'failed (BadPacketsD|WrongTurn)\b', flag['line']) is not None)


def positive_control_ncp(flag):
    return (flag['window'].startswith('positive-control') and flag['player'] == 'Maceattacker'
            and flag['details'].startswith('check=NET_WRONGTURN,'))


def positive_control_grim(flag):
    return (flag['window'].startswith('positive-control') and flag['player'] == 'Maceattacker'
            and flag['details'].startswith('check=BadPacketsD,'))


def complete_receipt(receipt):
    return (receipt.get('complete') is True and type(receipt.get('submitted')) is int
            and type(receipt.get('written')) is int and receipt['submitted'] >= 0
            and receipt['submitted'] == receipt['written'])


def main(root):
    root = pathlib.Path(root)
    summary = json.loads((root / 'summary.json').read_text())
    summary['analyzer_sha256'] = hashlib.sha256(pathlib.Path(__file__).read_bytes()).hexdigest()
    log = (root / 'server/logs/latest.log').read_text(encoding='utf8', errors='replace').splitlines()
    current = 'startup'
    flags = []
    for ordinal, line in enumerate(log, 1):
        match = re.search(r'MCHECK WINDOW (\S+)', line)
        if match:
            current = match[1]
        if re.search(r'Mace(attacker|target).*?(failed|violated)', line, re.I):
            flags.append({'log_line': ordinal, 'window': current, 'line': line})
    observation_files = list((root / 'server/plugins/MaceObserver').glob('observations-*.tsv'))
    if 'observation_files' in summary:
        observation_files = [file for file in observation_files if file.name in summary['observation_files']]
    observations = []
    for file in observation_files:
        observations.extend(csv.DictReader(file.open(encoding='utf8'), delimiter='\t'))
    observations.sort(key=lambda event: (int(event['nanos']), int(event['ordinal'])))
    ncp_flags = [event for event in observations if event['event'] == 'NCP_FLAG']
    grim_flags = [event for event in observations if event['event'] == 'GRIM_FLAG']
    summary['grim_flags_all_windows'] = grim_flags
    summary['passive_observer_ready'] = any(event['event'] == summary['anticheat'].upper() + '_OBSERVER_READY'
                                            for event in observations)
    receipt = [event for event in observations if event['event'] == 'PRE_ATTACK']
    damage = [event for event in observations if event['event'] == 'DAMAGE']
    client_packets = []
    for file in (root / 'attacker').glob('packets-*.tsv'):
        client_packets.extend(csv.DictReader(file.open(encoding='utf8'), delimiter='\t'))
    client_packets.sort(key=lambda packet: int(packet['nanos']))
    states_file = root / 'attacker/states.jsonl'
    states = [json.loads(line) for line in states_file.read_text().splitlines() if line.strip()] if states_file.exists() else []
    target_states_file = root / 'target/states.jsonl'
    target_states = [json.loads(line) for line in target_states_file.read_text().splitlines() if line.strip()] if target_states_file.exists() else []
    ticks_file = root / 'attacker/ticks.tsv'
    tick_gaps = list(csv.DictReader(ticks_file.open(), delimiter='\t')) if ticks_file.exists() else []
    controls_file = root / 'controls.jsonl'
    controls = [json.loads(line) for line in controls_file.read_text().splitlines() if line.strip()] if controls_file.exists() else []
    setup_errors = [event for event in observations if event['event'] == 'OBSERVER_ERROR']
    setup_errors.extend({'log_line': ordinal, 'details': line} for ordinal, line in enumerate(log, 1)
                         if 'Could not load plugin' in line or ('Error occurred while enabling' in line))
    setup_errors.extend({'path': str(file.relative_to(root)), 'details': file.read_text()}
                        for file in root.glob('*/diagnostic-error.txt'))
    setup_errors.extend({'path': str(file.relative_to(root)), 'details': file.read_text()}
                        for file in root.glob('resources-error.txt'))
    setup_errors.extend({'log_line': ordinal, 'details': line} for ordinal, line in enumerate(log, 1)
                         if 'MaceReceiptObserver' in line and re.search(r'exception|hook failure|failed', line, re.I))
    setup_errors.extend({'details': 'Driver source changed during measurement: ' + path}
                        for path in summary.get('driver_source_changes', []))
    summary['flags_all_windows'] = flags
    summary['ncp_flags_all_windows'] = ncp_flags
    summary['server_observer_errors'] = setup_errors
    summary['observed_clients'] = sorted(set(event['player'] for event in observations if event['event'] == 'OBSERVER_ACTIVE'))
    summary['log_flags_by_player'] = {player: [flag for flag in flags if player in flag['line']]
                                      for player in ['Maceattacker', 'Macetarget']}
    summary['server_timing_by_window'] = {}
    for event in observations:
        if event['event'] == 'TICK' and 'gap_ms=' in event['details']:
            summary['server_timing_by_window'].setdefault(event['window'], []).append(float(event['details'].split('gap_ms=')[1]))
    for window, gaps in summary['server_timing_by_window'].items():
        summary['server_timing_by_window'][window] = {
            'samples': len(gaps), 'median_ms': statistics.median(gaps), 'max_ms': max(gaps),
            'mean_tps': 1000 / statistics.mean(gaps) if statistics.mean(gaps) else None}
    network_file = root / 'network.jsonl'
    if network_file.exists():
        network = [json.loads(line) for line in network_file.read_text().splitlines() if line.strip()]
        summary['relay_errors'] = [event for event in network if 'error' in event]
        network = [event for event in network if 'requested_ms' in event]
        summary['relay_timing'] = {}
        for delay in sorted(set(event['requested_ms'] for event in network)):
            actual = [(event['released_ns'] - event['received_ns']) / 1e6 for event in network if event['requested_ms'] == delay]
            summary['relay_timing'][str(delay)] = {'samples': len(actual), 'min_ms': min(actual),
                                                  'median_ms': statistics.median(actual), 'max_ms': max(actual)}
    for trial in summary['trials']:
        window = ('baseline-' if trial['baseline'] else 'active-') + trial['name']
        trial['flags'] = [flag for flag in flags if flag['window'] == window]
        trial['ncp_flags'] = [flag for flag in ncp_flags if flag['window'] == window]
        trial['grim_flags'] = [flag for flag in grim_flags if flag['window'] == window]
        trial['server_pre_attack'] = [event for event in receipt if event['window'] == window and event['player'] == 'Maceattacker']
        trial['server_damage'] = [event for event in damage if event['window'] == window and event['player'] == 'Maceattacker']
        trial_states = [state for state in states if str(state.get('revision', '')).isdigit()
                        and int(trial.get('active_revision', -1)) <= int(state['revision']) < int(trial.get('cleanup_revision', -1))]
        trial['ownership_observed'] = {'pearlCatch': any(state.get('pearlOwnsActions') for state in trial_states),
                                        'autoMaceRotation': any(state.get('ownsRotation') for state in trial_states),
                                        'silentAimEnabled': any(state.get('silentAim') for state in trial_states),
                                        'simultaneousRotationOwnership': any(state.get('ownsRotation') and state.get('silentAim')
                                                                             for state in trial_states)}
        moving_states = [state for state in target_states if str(state.get('revision', '')).isdigit()
                         and int(trial.get('target_revision', -1)) <= int(state['revision'])
                         < int(trial.get('target_cleanup_revision', -1)) and state.get('connected')]
        trial['target_movement_observed'] = {
            'samples': len(moving_states),
            'horizontal_span': max((state['x'] for state in moving_states), default=0)
                               - min((state['x'] for state in moving_states), default=0),
            'airborne_samples': sum(not state.get('ground', True) for state in moving_states),
            'descending_samples': sum(state.get('vy', 0) < -.1 for state in moving_states)}
        trial['no_flag_check'] = 'FAIL' if trial['flags'] or trial['ncp_flags'] or trial['grim_flags'] else 'NO_FLAGS_OBSERVED'
        trial['attacks'] = len(trial['server_pre_attack'])
        trial['aligned_attacks'] = sum('aligned=true' in event['details'] for event in trial['server_pre_attack'])
        trial['visible_attacks'] = sum('visible=true' in event['details'] for event in trial['server_pre_attack'])
        packets = [row for row in client_packets if row['direction'] == 'out' and row['revision'].isdigit()
                   and int(trial.get('active_revision', -1)) <= int(row['revision']) < int(trial.get('cleanup_revision', -1))]
        incoming = [row for row in client_packets if row['direction'] == 'in' and row['revision'].isdigit()
                    and int(trial.get('active_revision', -1)) <= int(row['revision']) < int(trial.get('cleanup_revision', -1))]
        gaps = [float(row['gap_ms']) for row in tick_gaps if row['revision'].isdigit()
                and int(trial.get('active_revision', -1)) <= int(row['revision']) < int(trial.get('cleanup_revision', -1))]
        trial['client_tick_gaps'] = {'samples': len(gaps), 'median_ms': statistics.median(gaps) if gaps else None,
                                    'max_ms': max(gaps, default=None)}
        trial['server_tick_timing'] = summary['server_timing_by_window'].get(window, {})
        trial['drop_observed'] = {
            'max_vanilla_fall': max((state.get('fall', 0) for state in trial_states), default=0),
            'qualifying_descent_samples': sum(state.get('connected') and not state.get('ground', True)
                    and state.get('vy', 0) < -.1 and state.get('fall', 0) >= 3 for state in trial_states),
            'pearl_owned_qualifying_descent_samples': sum(state.get('connected') and state.get('pearlOwnsActions')
                    and not state.get('ground', True) and state.get('vy', 0) < -.1 and state.get('fall', 0) >= 3
                    for state in trial_states)}
        attacks_in_tick = 0
        max_attacks = 0
        slot_after_attack = 0
        outgoing_attacks = 0
        swings = 0
        uses = 0
        attack_ticks = []
        attack_after_movement = 0
        moves_in_tick = 0
        maximum_moves = 0
        wire_tick = 0
        tick_packets = []
        movement_errors = []
        explained_extra_movement = []

        def inspect_movement(rows, tick):
            moves = [row for row in rows if row['packet'] == 'MOVE']
            if len(moves) <= 1:
                return
            confirms = sum('accept_teleportation' in row['packet'] for row in rows)
            look_only = sum(row['details'].startswith('x=NaN,y=NaN,z=NaN,') for row in moves)
            item_looks = min(look_only, sum(row['packet'] == 'USE' for row in rows)) if trial['mode'] == 'pearl-ownership' else 0
            observation = {'wire_tick': tick, 'moves': len(moves), 'teleport_confirms': confirms,
                           'pearl_item_looks': item_looks, 'packets': rows}
            (explained_extra_movement if len(moves) <= 1 + confirms + item_looks else movement_errors).append(observation)

        for packet in packets:
            if packet['packet'] == 'TICK_END':
                inspect_movement(tick_packets, wire_tick)
                tick_packets = []
                attacks_in_tick = 0
                wire_tick += 1
                moves_in_tick = 0
            else:
                tick_packets.append(packet)
            if packet['packet'] == 'MOVE':
                moves_in_tick += 1
                maximum_moves = max(maximum_moves, moves_in_tick)
            if packet['packet'] == 'INTERACT_ENTITY' and packet['details'] == 'action=attack':
                attacks_in_tick += 1
                outgoing_attacks += 1
                attack_ticks.append(wire_tick)
                attack_after_movement += moves_in_tick > 0
                max_attacks = max(max_attacks, attacks_in_tick)
            if packet['packet'] == 'SLOT' and attacks_in_tick:
                slot_after_attack += 1
            swings += packet['packet'] == 'SWING'
            uses += packet['packet'] == 'USE'
        inspect_movement(tick_packets, wire_tick)
        trial['client_sequence'] = {'outgoing_attacks': outgoing_attacks, 'swings': swings,
                                    'max_attacks_per_wire_tick': max_attacks, 'slots_after_attack': slot_after_attack,
                                    'attack_wire_ticks': attack_ticks, 'uses': uses,
                                    'attacks_after_movement': attack_after_movement, 'max_moves_per_wire_tick': maximum_moves,
                                    'unexplained_movement_ticks': movement_errors,
                                    'explained_extra_movement': explained_extra_movement}
        accepted_damage = [event for event in trial['server_damage'] if 'cancelled=false' in event['details']
                           and float(re.search(r'final=([\d.Ee+-]+)', event['details']).group(1)) > 0]
        trial['accepted_damage_events'] = len(accepted_damage)
        trial['functional_result'] = ('PASS' if trial['damage_observed'] and trial['attacks'] > 0
                                     and outgoing_attacks > 0 and accepted_damage else 'FAIL') if trial['expect'] == 'attack' else 'REQUIRES_SEQUENCE_REVIEW'
        if trial['expect'] == 'cancel':
            trial['functional_result'] = 'PASS' if trial['attacks'] == 0 and outgoing_attacks == 0 else 'FAIL'
        if trial['expect'] == 'shield-baseline':
            trial['functional_result'] = 'PASS' if trial['attacks'] == 1 and not trial['damage_observed'] else 'FAIL'
        if trial['expect'] == 'axe-mace':
            weapons = [re.search(r'weapon=([A-Z_]+)', event['details']).group(1) for event in trial['server_pre_attack']]
            trial['functional_result'] = 'PASS' if weapons == ['DIAMOND_AXE', 'MACE'] else 'FAIL'
            if (not trial['damage_observed'] or not trial['server_pre_attack']
                    or 'target_blocking=true' not in trial['server_pre_attack'][0]['details']
                    or not any('weapon=MACE,' in event['details'] for event in accepted_damage)):
                trial['functional_result'] = 'FAIL'
            if len(trial['server_pre_attack']) == 2:
                follow_up = trial['server_pre_attack'][1]['details']
                shield_cooldown = re.search(r'target_shield_cooldown=(\d+)', follow_up)
                trial['real_shield_disable_observed'] = ('target_blocking=false' in follow_up
                                                        and shield_cooldown is not None and int(shield_cooldown.group(1)) > 0)
                if not trial['real_shield_disable_observed']:
                    trial['functional_result'] = 'FAIL'
        if trial['expect'] == 'cancel-follow-up':
            weapons = [re.search(r'weapon=([A-Z_]+)', event['details']).group(1) for event in trial['server_pre_attack']]
            if not trial.get('interruption_after_opener_requested') or 'DIAMOND_AXE' not in weapons:
                trial['functional_result'] = 'NOT_EXERCISED'
            else:
                trial['functional_result'] = 'PASS' if weapons == ['DIAMOND_AXE'] else 'FAIL'
            if trial.get('interruption_requested_nanos'):
                requested = trial['interruption_requested_nanos']
                opener_before_request = any('weapon=DIAMOND_AXE,' in event['details'] and int(event['nanos']) < requested
                                            for event in trial['server_pre_attack'])
                observed = (any(row['packet'] == 'CORRECTION' and int(row['nanos']) >= requested for row in incoming)
                            if trial['mode'] == 'correction' else any(abs(state.get('x', 0)) >= 7.5 for state in moving_states))
                trial['interruption_observed'] = opener_before_request and observed
                if not trial['interruption_observed']:
                    trial['functional_result'] = 'NOT_EXERCISED'
        if trial['aligned_attacks'] != trial['attacks'] or trial['visible_attacks'] != trial['attacks']:
            trial['functional_result'] = 'FAIL'
        if packets and (max_attacks > 1 or slot_after_attack > 0 or attack_after_movement > 0
                        or outgoing_attacks + uses != swings or movement_errors):
            trial['functional_result'] = 'FAIL'
        if outgoing_attacks != trial['attacks']:
            trial['functional_result'] = 'FAIL'
        if trial['mode'] == 'pearl-ownership' and (not trial['ownership_observed']['pearlCatch'] or uses != 2):
            trial['functional_result'] = 'NOT_EXERCISED'
        if trial.get('pearl_trigger') == 'client-thread-before-actions':
            trigger = next((state for state in trial_states if state.get('pearlTriggerNanos', 0) > 0), None)
            trial['pearl_trigger_receipt'] = ({key: trigger.get(key) for key in
                ('pearlTriggerNanos', 'pearlTriggerAge', 'pearlOwnsActions')} if trigger else None)
            if trigger is None or not trigger.get('pearlOwnsActions'):
                trial['functional_result'] = 'NOT_EXERCISED'
        if trial['expect'] == 'cancel' and trial['attacks'] == 0 and outgoing_attacks == 0:
            if trial['drop_observed']['qualifying_descent_samples'] == 0:
                trial['functional_result'] = 'NOT_EXERCISED'
            if trial['mode'] == 'pearl-ownership' and trial['drop_observed']['pearl_owned_qualifying_descent_samples'] == 0:
                trial['functional_result'] = 'NOT_EXERCISED'
        if trial['mode'] == 'ownership' and not trial['ownership_observed']['simultaneousRotationOwnership']:
            trial['functional_result'] = 'NOT_EXERCISED'
        movement = trial['target_movement_observed']
        if 'target_revision' in trial:
            if ((trial['mode'] == 'strafe' and movement['horizontal_span'] < .5)
                    or (trial['mode'] == 'jump' and movement['airborne_samples'] == 0)
                    or (trial['mode'] == 'fall' and movement['descending_samples'] == 0)):
                trial['functional_result'] = 'NOT_EXERCISED'
        if trial.get('stall_ms_requested'):
            applied_stalls = [int(event['settings']['revision']) for event in controls if event['role'] == 'attacker'
                              and event['settings'].get('stallMs') == trial['stall_ms_requested']
                              and int(trial['active_revision']) <= int(event['settings']['revision']) < int(trial['cleanup_revision'])]
            trial['stall_exercised'] = (any(int(state['revision']) in applied_stalls for state in trial_states)
                                       and max(gaps, default=0) >= trial['stall_ms_requested'] * .95)
            if not trial['stall_exercised']:
                trial['functional_result'] = 'NOT_EXERCISED'
        if trial['mode'] == 'slow-tps':
            trial['reduced_tps_observed'] = trial['server_tick_timing'].get('median_ms', 0) >= 80
            if not trial['reduced_tps_observed']:
                trial['functional_result'] = 'NOT_EXERCISED'
        if any('cancelled=true' in event['details'] or 'will_attack=false' in event['details'] for event in trial['server_pre_attack']):
            trial['functional_result'] = 'FAIL'
    summary['positive_control'] = [flag for flag in flags if positive_control_log(flag)]
    summary['positive_control_ncp'] = [flag for flag in ncp_flags if positive_control_ncp(flag)]
    summary['positive_control_grim'] = [flag for flag in grim_flags if positive_control_grim(flag)]
    summary['invalid_pitch_packets'] = [row for row in client_packets if row['direction'] == 'out'
                                        and row['packet'] == 'MOVE' and 'pitch=100.0,' in row['details']
                                        and (not summary.get('positive_control_revision')
                                             or row['revision'] == summary['positive_control_revision'])]
    summary['positive_control_pass'] = (bool(summary['invalid_pitch_packets'])
                                         and (bool(summary['positive_control_grim']) if summary['anticheat'] == 'grim'
                                             else any('WRONGTURN' in flag['details'] and flag['player'] == 'Maceattacker'
                                                       for flag in summary['positive_control_ncp'])))
    summary['anticheat_identities'] = [line for line in log if any(marker in line for marker in [
        'This server is running Paper version', 'Grim Version:', 'NoCheatPlus v', 'ProtocolLib v',
        'Available (and activated) packet level hooks', 'MaceReceiptObserver'])]
    summary['disconnects_and_kicks'] = [line for line in log if re.search(
        r'(Maceattacker|Macetarget).*?(lost connection|was kicked|logged in)|Disconnecting (Maceattacker|Macetarget)', line)]
    summary['client_timing'] = {}
    for role in ['attacker', 'target']:
        file = root / role / 'ticks.tsv'
        if file.exists():
            gaps = [float(row['gap_ms']) for row in csv.DictReader(file.open(), delimiter='\t') if row.get('gap_ms')]
            summary['client_timing'][role] = {'samples': len(gaps), 'min_ms': min(gaps, default=None),
                                             'max_ms': max(gaps, default=None), 'median_ms': statistics.median(gaps) if gaps else None,
                                             'under_10ms': sum(gap < 10 for gap in gaps), 'over_200ms': sum(gap > 200 for gap in gaps)}
    summary['missing_cases'] = sorted(REQUIRED_CASES - {trial['name'] for trial in summary['trials']})
    summary['full_matrix'] = not summary['missing_cases']
    summary['executed_cases_functional_pass'] = bool(summary['trials']) and all(t['functional_result'] == 'PASS' for t in summary['trials'])
    summary['unexercised_cases'] = [trial['name'] for trial in summary['trials'] if trial['functional_result'] == 'NOT_EXERCISED']
    summary['coverage_complete'] = summary['full_matrix'] and not summary['unexercised_cases']
    summary['functional_pass'] = summary['complete'] and summary['full_matrix'] and summary['executed_cases_functional_pass']
    if summary.get('passive_log_format') == 2:
        summary['passive_log_complete'] = all(
            complete_receipt(summary.get('passive_log_receipts', {}).get(role, {}))
            for role in ('attacker', 'target'))
        summary['functional_pass'] &= summary['passive_log_complete']
        summary['coverage_complete'] &= summary['passive_log_complete']
    if summary.get('server_log_format') == 1:
        receipt = summary.get('server_log_receipt', {})
        summary['server_log_complete'] = (complete_receipt(receipt)
            and receipt.get('observations') in summary.get('observation_files', []))
        summary['functional_pass'] &= summary['server_log_complete']
        summary['coverage_complete'] &= summary['server_log_complete']
    summary['inputs_unchanged'] = (summary.get('exe_unchanged') is True
        and not summary.get('driver_source_changes') and not summary.get('input_changes')
        and not summary.get('configuration_changes'))
    summary['functional_pass'] &= summary['inputs_unchanged'] and not setup_errors
    summary['coverage_complete'] &= not setup_errors
    gameplay_flags = [flag for flag in flags if not positive_control_log(flag)]
    gameplay_ncp_flags = [flag for flag in ncp_flags if not positive_control_ncp(flag)]
    gameplay_grim_flags = [flag for flag in grim_flags if not positive_control_grim(flag)]
    summary['ordinary_flags'] = gameplay_flags
    summary['ordinary_ncp_flags'] = gameplay_ncp_flags
    summary['ordinary_grim_flags'] = gameplay_grim_flags
    if summary.get('invalid_movement_controls'):
        summary['negative_movement_control_results'] = []
        for control in summary.get('negative_controls', []):
            window = 'negative-' + control['axis']
            failures = [flag for flag in gameplay_ncp_flags if flag['window'] == window
                        and flag['details'].startswith('check=MOVING_')]
            summary['negative_movement_control_results'].append({**control, 'detected': bool(failures),
                                                                 'movement_flags': failures})
        summary['negative_movement_controls_pass'] = (len(summary['negative_movement_control_results']) == 2
            and all(control['detected'] for control in summary['negative_movement_control_results']))
    modules = [trial for trial in summary['trials'] if not trial['baseline']]
    summary['module_trial_counts'] = {
        'total': len(modules),
        'flagged': sum(trial['no_flag_check'] == 'FAIL' for trial in modules),
        'functional_passed': sum(trial['functional_result'] == 'PASS' for trial in modules),
        'console_flag_lines': sum(len(trial['flags']) for trial in modules),
        'passive_flag_events': sum(len(trial['ncp_flags']) + len(trial['grim_flags']) for trial in modules)}
    summary['anticheat_no_flag_pass'] = (summary['complete'] and summary['full_matrix'] and summary['positive_control_pass']
                                       and summary['observed_clients'] == ['Maceattacker', 'Macetarget']
                                         and summary['passive_observer_ready'] and not setup_errors
                                          and summary.get('passive_log_complete', True)
                                          and summary.get('server_log_complete', True)
                                          and summary['inputs_unchanged']
                                        and not gameplay_flags and not gameplay_ncp_flags and not gameplay_grim_flags)
    analysis_file = root / 'analysis.json'
    if analysis_file.exists():
        history = root / 'analysis-history'
        history.mkdir(exist_ok=True)
        previous = hashlib.sha256(analysis_file.read_bytes()).hexdigest()
        archive = history / ('analysis-' + previous + '.json')
        if not archive.exists():
            shutil.copy2(analysis_file, archive)
    analysis_file.write_text(json.dumps(summary, indent=2), encoding='utf8')
    print(json.dumps({key: summary[key] for key in ['complete', 'positive_control_pass', 'functional_pass', 'anticheat_no_flag_pass', 'server_observer_errors']}, indent=2))
    for trial in summary['trials']:
        print(trial['name'], trial['attacks'], trial['aligned_attacks'], trial['functional_result'], trial['no_flag_check'])


if __name__ == '__main__':
    main(sys.argv[1])
