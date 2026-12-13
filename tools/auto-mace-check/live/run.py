"""Built by Olivia — https://discord.gg/TuYdwURgMH
Two real vanilla clients, EXE attachment, isolated dedicated server.
"""
import argparse
import csv
import hashlib
import json
import pathlib
import shutil
import subprocess
import sys
import time
import traceback
from resources import ResourceMonitor

REPO = pathlib.Path(__file__).resolve().parents[3]
ROOT = REPO / 'build/auto-mace-live'


class Run:
    def __init__(self, args):
        self.args = args
        self.output = ROOT / 'reports' / args.name
        self.output.mkdir(parents=True, exist_ok=False)
        self.server_dir = ROOT / args.anticheat
        if getattr(args, 'ncp_model', None):
            if args.anticheat != 'ncp':
                raise ValueError('--ncp-model requires --anticheat ncp')
            candidate_receipt = pathlib.Path(args.ncp_model).resolve()
            candidate = json.loads(candidate_receipt.read_text(encoding='utf8'))
            candidate_jar = REPO / candidate['candidate_jar']
            if hashlib.sha256(candidate_jar.read_bytes()).hexdigest() != candidate['candidate_sha256']:
                raise RuntimeError('Local NCP model differs from its build receipt')
            # Keep Paper's deeply nested dependency paths below Windows' legacy path limit.
            self.server_dir = ROOT / ('nm-' + hashlib.sha256(args.name.encode()).hexdigest()[:8])
            self.server_dir.mkdir(exist_ok=False)
            for name in ('server.properties', 'eula.txt', 'bukkit.yml', 'spigot.yml', 'permissions.yml', 'ops.json'):
                if (ROOT / 'ncp' / name).exists():
                    shutil.copy2(ROOT / 'ncp' / name, self.server_dir / name)
            for name in ('config', 'plugins/NoCheatPlus', 'plugins/MaceObserver', 'libraries', 'versions', 'cache'):
                source = ROOT / 'ncp' / name
                if source.exists():
                    shutil.copytree(source, self.server_dir / name,
                                    ignore=shutil.ignore_patterns('observations-*.tsv', 'commands.txt', '*.log'))
            for name in ('MaceObserver.jar', 'ProtocolLib-Spigot-20261208.jar'):
                shutil.copy2(ROOT / 'ncp/plugins' / name, self.server_dir / 'plugins' / name)
            shutil.copy2(candidate_jar, self.server_dir / 'plugins/NoCheatPlus-local-model.jar')
            self.ncp_model = {**candidate, 'receipt_path': str(candidate_receipt.relative_to(REPO)),
                              'server_directory': str(self.server_dir.relative_to(REPO))}
        self.commands = self.server_dir / 'plugins/MaceObserver/commands.txt'
        self.revision = 0
        self.barrier_revision = 0
        self.results = []
        self.server = None
        self.proxy = None
        self.resource_monitor = None
        self.started = time.time()
        self.movement_recovery = {}
        self.summary = {'started_utc': time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime()),
                        'anticheat': args.anticheat, 'exe': args.exe,
                         'ncp_model': getattr(self, 'ncp_model', None),
                        'exe_sha256': hashlib.sha256(pathlib.Path(args.exe).read_bytes()).hexdigest(),
                          'baseline_type': 'scripted vanilla input; not a human manual baseline',
                          'manual_aim_fixture': args.manual_aim,
                          'quick': args.quick, 'selected_cases': args.cases,
                          'drop_mode': args.drop_mode,
                           'recover_movement': args.recover_movement,
                           'baseline_cases': args.baseline_cases, 'latency_cases': args.latency_cases,
                           'baseline_weapon': args.baseline_weapon,
                           'production_hooks_removed_control': args.remove_production_hooks,
                            'platform_input': args.platform_input,
                             'matched_pose': args.matched_pose,
                            'passive_log_format': 2,
                            'server_log_format': 1,
                           'invalid_movement_controls': getattr(args, 'invalid_movement_controls', False),
                        'trials': self.results, 'complete': False}
        source_files = [REPO / 'src/main/java/dev/mccheat/AutoMaceModule.java',
                        REPO / 'src/main/java/dev/mccheat/SharedAimRay.java',
                        REPO / 'src/main/java/dev/mccheat/ClientFeatures.java',
                        REPO / 'src/main/java/dev/mccheat/PearlCatchModule.java',
                        REPO / 'src/main/java/dev/mccheat/SilentAim.java',
                        REPO / 'src/main/java/dev/mccheat/mixin/ClientConnectionMixin.java',
                        REPO / 'src/main/java/dev/mccheat/mixin/ClientPlayNetworkHandlerMixin.java',
                        ROOT / 'MaceObserver.jar', ROOT / 'artifacts.json',
                        REPO / 'build/runtime-check/runtime-check.jar']
        self.summary['inputs'] = [{'path': str(file.relative_to(REPO)), 'sha256': hashlib.sha256(file.read_bytes()).hexdigest()} for file in source_files if file.exists()]
        self.summary['configuration_inputs'] = [
            {'path': str(file.relative_to(REPO)), 'sha256': hashlib.sha256(file.read_bytes()).hexdigest()}
            for directory in (self.server_dir / 'config', self.server_dir / 'plugins/GrimAC', self.server_dir / 'plugins/NoCheatPlus')
            if directory.exists() for file in directory.rglob('*') if file.is_file() and file.suffix in ('.yml', '.yaml')]
        self.summary['driver_sources'] = [
            {'path': str(file.relative_to(REPO)), 'sha256': hashlib.sha256(file.read_bytes()).hexdigest()}
            for file in (REPO / 'tools/auto-mace-check/live').rglob('*')
            if file.is_file() and '__pycache__' not in file.parts and file.suffix != '.pyc']
        archived = self.output / 'inputs'
        archived.mkdir()
        for file in source_files:
            if file.exists() and file.suffix == '.jar':
                shutil.copy2(file, archived / file.name)
        shutil.copy2(ROOT / 'artifacts.json', self.output / 'artifacts.json')
        shutil.copytree(REPO / 'tools/auto-mace-check/live', self.output / 'drivers',
                        ignore=shutil.ignore_patterns('__pycache__', '*.pyc'))
        (self.output / 'summary.json').write_text(json.dumps(self.summary, indent=2))

    def console(self, *commands):
        with self.commands.open('a', encoding='utf8') as output:
            output.write('\n'.join(commands) + '\n')

    def control(self, role, **settings):
        self.revision += 1
        settings['revision'] = str(self.revision)
        with (self.output / 'controls.jsonl').open('a') as history:
            history.write(json.dumps({'role': role, 'nanos': time.perf_counter_ns(), 'settings': settings}) + '\n')
        output = self.output / role
        output.mkdir(exist_ok=True)
        text = ''.join(f'{key}={str(value).lower() if isinstance(value, bool) else value}\n' for key, value in settings.items())
        (output / 'control.tmp').write_text(text, encoding='ascii')
        for attempt in range(10):
            try:
                (output / 'control.tmp').replace(output / 'control.properties')
                break
            except PermissionError:
                if attempt == 9:
                    raise
                time.sleep(.01)
        return str(self.revision)

    @staticmethod
    def json_file(path):
        try:
            return json.loads(path.read_text())
        except (OSError, json.JSONDecodeError):
            return {}

    def state(self, role):
        for attempt in range(4):
            observed = self.json_file(self.output / role / 'state.json')
            if observed:
                return observed
            if attempt < 3:
                time.sleep(.005)
        return {}

    def applied(self, role, **settings):
        revision = self.control(role, **settings)
        self.wait(lambda: self.state(role).get('revision') == revision, 45, role + ' applied revision ' + revision)
        return revision

    def ensure_connected(self, role):
        self.applied(role, autoMace=False, silentAim=False, pearlCatch=False)
        recovery = self.movement_recovery.pop(role, None)
        if recovery and self.state(role).get('connected'):
            self.applied(role, disconnect=True, autoMace=False, silentAim=False, pearlCatch=False)
            self.wait(lambda: not self.state(role).get('connected'), 30, 'disconnected after recorded movement failure')
        if self.state(role).get('connected'):
            return
        player = 'Mace' + role
        self.wait(lambda: self.json_file(self.commands.parent / ('connection-' + player + '.json')).get('connected') is False,
                  45, 'server observed disconnected client: ' + role)
        disconnected = self.json_file(self.commands.parent / ('connection-' + player + '.json'))
        with (self.output / 'reconnection-attempts.jsonl').open('a') as history:
            history.write(json.dumps({'role': role, 'nanos': time.perf_counter_ns(),
                                      'reason': recovery or 'disconnected client',
                                      'server_disconnect': disconnected}) + '\n')
        if self.args.anticheat == 'ncp':
            # The official configuration enforces a 5000 ms relog timeout.
            time.sleep(6)
        self.applied(role, connect=25639)
        self.wait(lambda: self.state(role).get('connected') and self.state(role).get('screen') == 'none'
                  and self.state(role).get('age', 0) >= 20, 180, 'loaded reconnected client: ' + role)
        self.applied(role, autoMace=False, silentAim=False, pearlCatch=False)
        with (self.output / 'reconnections.jsonl').open('a') as history:
            history.write(json.dumps({'role': role, 'nanos': time.perf_counter_ns(),
                                      'reason': recovery or 'disconnected client',
                                      'server_disconnect': disconnected, 'state': self.state(role)}) + '\n')

    def queue_movement_recovery(self, window):
        if not self.args.recover_movement or self.args.anticheat != 'ncp':
            return
        for file in self.commands.parent.glob('observations-*.tsv'):
            if file.name in self.previous_observations:
                continue
            with file.open(encoding='utf8') as source:
                for event in csv.DictReader(source, delimiter='\t'):
                    if (event.get('window') == window and event.get('event') == 'NCP_FLAG'
                            and str(event.get('details', '')).startswith('check=MOVING_')):
                        role = {'Maceattacker': 'attacker', 'Macetarget': 'target'}.get(event['player'])
                        if role:
                            self.movement_recovery.setdefault(role, {'window': window, 'first_recorded_failure': event})

    def barrier(self, *commands):
        self.barrier_revision += 1
        token = self.args.name + '-' + str(self.barrier_revision)
        self.console(*commands, 'maceobserve barrier ' + token)
        self.wait(lambda: self.json_file(self.commands.parent / 'barrier.json').get('barrier') == token,
                  45, 'server command barrier ' + token)

    def profile(self, one_way_ms, jitter_ms):
        temporary = self.output / 'network.tmp'
        temporary.write_text(json.dumps({'one_way_ms': one_way_ms, 'jitter_ms': jitter_ms}))
        for attempt in range(10):
            try:
                temporary.replace(self.output / 'network.json')
                return
            except PermissionError:
                if attempt == 9:
                    raise
                time.sleep(.01)

    def wait(self, predicate, timeout=30, label='condition'):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            error = self.output / 'desktop-error.txt'
            if error.exists():
                raise RuntimeError(error.read_text(encoding='utf-8-sig'))
            for role in ['attacker', 'target']:
                error = self.output / role / 'error.txt'
                if error.exists():
                    raise RuntimeError(error.read_text())
            if predicate():
                return
            time.sleep(.1)
        raise TimeoutError(label)

    def window(self, name):
        self.barrier('maceobserve window ' + name)
        self.wait(lambda: self.json_file(self.commands.parent / 'window.json').get('window') == name,
                  45, 'server window ' + name)
        with (self.output / 'windows.jsonl').open('a') as output:
            output.write(json.dumps({'window': name, 'unix_ns': time.time_ns(), 'monotonic_ns': time.perf_counter_ns()}) + '\n')

    def start_server(self):
        self.previous_observations = {file.name for file in (self.commands.parent).glob('observations-*.tsv')}
        self.summary['installed_artifacts'] = []
        for record in json.loads((ROOT / 'artifacts.json').read_text()):
            downloaded = REPO / record['file']
            installed = downloaded if downloaded.name.startswith('paper-') else self.server_dir / 'plugins' / downloaded.name
            if not installed.exists():
                continue
            digest = hashlib.sha256(installed.read_bytes()).hexdigest()
            if digest != record['sha256']:
                raise RuntimeError('Installed official artifact differs: ' + str(installed))
            self.summary['installed_artifacts'].append({'path': str(installed.relative_to(REPO)), 'sha256': digest,
                                                         'size': installed.stat().st_size, 'url': record['url']})
        if getattr(self, 'ncp_model', None):
            local_jar = self.server_dir / 'plugins/NoCheatPlus-local-model.jar'
            self.summary['installed_artifacts'].append({'path': str(local_jar.relative_to(REPO)),
                'sha256': hashlib.sha256(local_jar.read_bytes()).hexdigest(), 'size': local_jar.stat().st_size,
                'url': None, 'origin': 'explicit local compatibility candidate; not an official NCP build'})
        properties = dict(line.split('=', 1) for line in (self.server_dir / 'server.properties').read_text().splitlines()
                          if '=' in line and not line.startswith('#'))
        if properties.get('server-ip') != '127.0.0.1' or properties.get('enable-rcon') != 'false' or properties.get('enable-query') != 'false':
            raise RuntimeError('Dedicated server must bind loopback with RCON and query disabled')
        old_log = self.server_dir / 'logs/latest.log'
        if old_log.exists():
            shutil.copy2(old_log, self.output / 'previous-server.log')
        self.commands.parent.mkdir(parents=True, exist_ok=True)
        transcript = (self.output / 'server-console.txt').open('w', encoding='utf8')
        server_heap = getattr(self.args, 'server_heap', '768M')
        self.server = subprocess.Popen(['java', '-Xms' + server_heap, '-Xmx' + server_heap, '-XX:ActiveProcessorCount=2',
                                         '-XX:+UseG1GC', '-XX:ReservedCodeCacheSize=96M',
                                         '-Xlog:gc*,safepoint:file=../reports/' + self.args.name + '/server-gc.log:time,uptime,level,tags',
                                         '-XX:StartFlightRecording=filename=../reports/' + self.args.name + '/server.jfr,settings=default,dumponexit=true,maxsize=32m',
                                        '-jar', '../downloads/paper-1.21.11-132.jar', '--nogui'],
                                       cwd=self.server_dir, stdin=subprocess.PIPE, stdout=transcript, stderr=subprocess.STDOUT, text=True)
        self.summary['owned_server'] = {'pid': self.server.pid, 'started_unix_ns': time.time_ns(),
                                         'cwd': str(self.server_dir), 'arguments': self.server.args}
        self.resource_monitor = ResourceMonitor(self.output, self.server.pid)
        self.wait(lambda: (self.output / 'server-console.txt').exists() and
                   'Done (' in (self.output / 'server-console.txt').read_text(encoding='utf8', errors='replace'), 360, 'server startup')
        if 'MCHECK OBSERVER READY' not in (self.output / 'server-console.txt').read_text(encoding='utf8', errors='replace'):
            raise RuntimeError('Server observer did not enable; see server-console.txt')
        # Passive official API listeners supply flag evidence without rewriting
        # or reloading the server configuration during a frozen matrix.
        if self.args.anticheat != 'grim':
            self.console('ncp version')
        self.barrier('forceload add -16 -16 16 16', 'gamerule minecraft:spawn_mobs false', 'time set noon', 'weather clear',
                     'fill -12 -60 -12 12 -40 12 air', 'fill -12 -61 -12 12 -61 12 stone')

    def trial(self, name, mode='stationary', baseline=False, x=.5, z=2.4, expect='attack', stall=False):
        self.window('setup-' + name)
        self.barrier('maceobserve disarm-interruption')
        self.ensure_connected('attacker')
        self.ensure_connected('target')
        self.barrier('tick rate 20', 'clear Maceattacker', 'clear Macetarget',
                     'kill @e[type=minecraft:ender_pearl]', 'kill @e[type=minecraft:wind_charge]',
                     'gamemode survival Maceattacker', 'gamemode survival Macetarget',
                     'fill -8 -60 -8 8 -40 8 air', 'fill -8 -61 -8 8 -61 8 stone',
                     f'tp Macetarget {x} -60 {z} -180 0', 'tp Maceattacker 0.5 -60 0.5 0 30',
                     'maceobserve fixture', 'item replace entity Maceattacker hotbar.0 with minecraft:mace',
                     'item replace entity Maceattacker hotbar.1 with minecraft:diamond_axe',
                     'item replace entity Maceattacker hotbar.4 with minecraft:diamond_sword',
                     'item replace entity Maceattacker hotbar.5 with minecraft:ender_pearl 8',
                     'item replace entity Maceattacker hotbar.6 with minecraft:wind_charge 8',
                     'item replace entity Macetarget weapon.offhand with minecraft:shield')
        time.sleep(2)
        self.wait(lambda: self.state('attacker').get('connected') and self.state('target').get('connected')
                  and self.state('attacker').get('ground') and self.state('attacker').get('mace')
                  and self.state('attacker').get('targets')
                  and abs(self.state('attacker').get('x', 99) - .5) < .1
                  and abs(self.state('attacker').get('z', 99) - .5) < .1,
                  label='grounded, inventory, connected target')
        target_settings = dict(yaw=-180, pitch=0)
        if mode in ['shield', 'interrupt', 'correction']:
            target_settings['shield'] = True
        if mode == 'strafe':
            target_settings['strafe'] = True
        if mode == 'jump':
            target_settings['jump'] = True
        target_revision = self.applied('target', **target_settings)
        settings = {'defaults': True, 'slot': (1 if mode == 'correction' or self.args.baseline_weapon == 'axe' else 0) if baseline else 4, 'yaw': 0 if baseline else 30,
                    'pitch': 45, 'autoMace': False,
                    'setting.stunSlam': 1 if mode in ['shield', 'interrupt', 'correction'] else 0,
                    'setting.requireFullCooldown': 0 if mode in ['shield', 'interrupt', 'correction'] else 1,
                    'setting.attackDelay': 0 if mode in ['shield', 'interrupt', 'correction'] else 100,
                    'saveSettings': True}
        if mode == 'slow-tps':
            self.console('tick rate 10')
        if mode in ['interrupt', 'correction']:
            settings['setting.axeShowTicks'] = 4
        if mode == 'pearl-ownership':
            settings['pearlDelay'] = 6
        if mode == 'blocked':
            self.console('fill -3 -60 1 3 -40 1 stone')
        self.applied('attacker', **settings)
        time.sleep(1)
        if mode in ['shield', 'interrupt', 'correction']:
            self.wait(lambda: self.state('target').get('blocking'), label='real target raised shield')
        self.barrier('maceobserve status')
        if self.args.drop_mode in ['supported', 'walk']:
            self.barrier('setblock 0 -55 0 stone', 'tp Maceattacker 0.5 -54 0.5')
            self.wait(lambda: self.state('attacker').get('ground')
                      and abs(self.state('attacker').get('y', 0) + 54) < .01,
                       label='supported launch platform')
            if self.args.platform_input:
                requested_tap = time.perf_counter_ns()
                self.applied('attacker', **{**settings, 'groundTap': True,
                                           **({'yaw': 0} if self.args.matched_pose else {})})
                self.wait(lambda: self.state('attacker').get('groundTapReleasedNanos', 0) > requested_tap
                          and self.state('attacker').get('ground')
                          and abs(self.state('attacker').get('vx', 1)) < .003
                          and abs(self.state('attacker').get('vz', 1)) < .003,
                           15, 'one vanilla grounded input and natural stop on the platform')
                if self.args.matched_pose:
                    self.applied('attacker', **settings)
            # Allow an ordinary periodic grounded movement before removing support.
            time.sleep(1.2)
            self.barrier('maceobserve status')
        self.window(('baseline-' if baseline else 'active-') + name)
        if mode in ['interrupt', 'correction']:
            self.barrier('maceobserve arm-interruption ' + mode + ' ' + ('baseline-' if baseline else 'active-') + name)
        launch_state = self.state('attacker')
        before = self.state('target').get('health')
        active = {'autoMace': not baseline, 'baseline': baseline, 'saveSettings': True,
                  'manualAim': self.args.manual_aim and not baseline}
        if mode == 'pearl-ownership':
            active['pearlOnDescent'] = True
        if self.args.drop_mode == 'walk':
            active['forward'] = True
        if baseline and mode == 'strafe':
            active['baselineTrack'] = True
        if mode == 'ownership':
            active['silentAim'] = True
        active_revision = self.applied('attacker', **active)
        self.barrier('setblock 0 -55 0 air' if self.args.drop_mode == 'supported'
                     else 'maceobserve status' if self.args.drop_mode == 'walk' else 'tp Maceattacker 0.5 -54 0.5')
        start = time.monotonic()
        interrupted = False
        interruption_nanos = None
        moved = False
        walk_released_nanos = None
        while time.monotonic() - start < (5 if mode == 'slow-tps' else 3.5):
            elapsed = time.monotonic() - start
            if self.args.drop_mode == 'walk' and walk_released_nanos is None and self.state('attacker').get('fall', 0) > .1:
                walk_released_nanos = time.perf_counter_ns()
                self.applied('attacker', **{**active, 'forward': False})
            if mode == 'fall' and elapsed > .15 and not moved:
                target_revision = self.applied('target', yaw=-180, pitch=0)
                self.console('tp Macetarget 0.5 -57 2')
                moved = True
            if stall and elapsed > .25 and not moved:
                self.control('attacker', autoMace=not baseline, baseline=baseline, stallMs=250)
                moved = True
            time.sleep(.05)
        interruption = self.json_file(self.commands.parent / 'interruption.json')
        if (mode in ['interrupt', 'correction'] and interruption.get('window') == ('baseline-' if baseline else 'active-') + name
                and interruption.get('applied')):
            interrupted = True
            interruption_nanos = interruption['requested_nanos']
        self.window('cleanup-' + name)
        cleanup_revision = self.applied('attacker', autoMace=False, silentAim=False, pearlCatch=False)
        target_cleanup_revision = self.applied('target')
        self.barrier('maceobserve status', 'tick rate 20', 'tp Maceattacker 0.5 -60 0.5', 'tp Macetarget 0.5 -60 2.4')
        time.sleep(1.5)
        after = self.state('target').get('health')
        result = {'name': name, 'mode': mode, 'baseline': baseline, 'expect': expect,
                   'active_revision': active_revision, 'cleanup_revision': cleanup_revision,
                   'target_revision': target_revision, 'target_cleanup_revision': target_cleanup_revision,
                   'interruption_after_opener_requested': interrupted,
                    'interruption_requested_nanos': interruption_nanos, 'stall_ms_requested': 250 if stall else 0,
                    'interruption_trigger': 'server-axe-event' if mode in ['interrupt', 'correction'] else None,
                    'pearl_trigger': 'client-thread-before-actions' if mode == 'pearl-ownership' else None,
                    'walk_input_released_nanos': walk_released_nanos,
                    'launch_state': launch_state,
                   'network_profile': json.loads((self.output / 'network.json').read_text()) if (self.output / 'network.json').exists() else {'direct_loopback': True},
                   'health_before': before, 'health_after': after, 'damage_observed': before is not None and after is not None and after < before,
                   'attacker_end': self.state('attacker'), 'target_end': self.state('target')}
        self.results.append(result)
        self.queue_movement_recovery(('baseline-' if baseline else 'active-') + name)
        self.queue_movement_recovery('cleanup-' + name)
        (self.output / 'summary.json').write_text(json.dumps(self.summary, indent=2))
        print(json.dumps({key: result[key] for key in ['name', 'health_before', 'health_after', 'damage_observed']}), flush=True)

    def positive_control(self):
        self.summary['positive_control_attempted'] = True
        self.window('setup-positive-control')
        self.ensure_connected('attacker')
        self.window('positive-control')
        self.summary['positive_control_revision'] = self.applied('attacker', autoMace=False, silentAim=False,
                                                               pearlCatch=False, invalidPitch=True)
        time.sleep(4)
        self.window('positive-control-cleanup')

    def invalid_movement_controls(self):
        for axis in ('vertical', 'horizontal'):
            self.ensure_connected('attacker')
            self.window('setup-negative-' + axis)
            self.barrier('tp Maceattacker 0.5 -60 0.5 0 0')
            time.sleep(1)
            self.window('negative-' + axis)
            revision = self.applied('attacker', autoMace=False, invalidMovement=axis, forward=True)
            time.sleep(2)
            self.applied('attacker', autoMace=False, forward=False)
            self.summary.setdefault('negative_controls', []).append({'axis': axis, 'revision': revision})
            self.window('cleanup-negative-' + axis)
            self.queue_movement_recovery('negative-' + axis)

    def run(self):
        try:
            self.start_server()
            subprocess.run(['powershell', '-NoProfile', '-File', str(REPO / 'tools/auto-mace-check/live/dispatch.ps1'),
                            '-Run', str(self.output.relative_to(REPO)), '-Executable', self.args.exe], check=True)
            self.wait(lambda: (self.output / 'desktop-ready.json').exists(), 360, 'desktop attachment')
            port = 25619 if self.args.anticheat == 'grim' else 25629
            self.profile(0, 0)
            relay_log = (self.output / 'relay-console.txt').open('w', encoding='utf8')
            self.proxy = subprocess.Popen([sys.executable, '-u', str(REPO / 'tools/auto-mace-check/live/proxy.py'), str(self.output), str(port)],
                                           stdout=relay_log, stderr=subprocess.STDOUT)
            self.summary['owned_relay'] = {'pid': self.proxy.pid, 'started_unix_ns': time.time_ns(),
                                           'arguments': self.proxy.args}
            self.wait(lambda: (self.output / 'relay-ready.json').exists(), 20, 'relay bound to loopback')
            for role in ['attacker', 'target']:
                if self.args.remove_production_hooks:
                    self.applied(role, removeProductionHooks=True, autoMace=False, silentAim=False, pearlCatch=False)
                self.control(role, connect=25639)
                self.wait(lambda: self.state(role).get('connected') and self.state(role).get('screen') == 'none'
                          and self.state(role).get('age', 0) >= 20, 180, 'loaded connected client: ' + role)
            time.sleep(5)
            def baseline_selected(name):
                return not self.args.baseline_cases or name in self.args.baseline_cases.split(',')
            for index in range(2):
                if baseline_selected('vanilla-' + str(index)):
                    self.trial('vanilla-' + str(index), baseline=True)
            if not self.args.quick:
                if baseline_selected('vanilla-shield'):
                    self.trial('vanilla-shield', 'shield', baseline=True, expect='shield-baseline')
                if baseline_selected('vanilla-strafe'):
                    self.trial('vanilla-strafe', 'strafe', baseline=True, z=2.0)
                if baseline_selected('vanilla-stall'):
                    self.trial('vanilla-stall', baseline=True, stall=True)
                if baseline_selected('vanilla-low-tps'):
                    self.trial('vanilla-low-tps', 'slow-tps', baseline=True)
                if baseline_selected('vanilla-correction'):
                    self.trial('vanilla-correction', 'correction', baseline=True, expect='cancel-follow-up')
            cases = [('stationary', 'stationary', .5, 2.4, 'attack'),
                     ('strafe', 'strafe', .5, 2.0, 'attack'), ('jump', 'jump', .5, 2.0, 'attack'),
                     ('falling-target', 'fall', .5, 2.0, 'attack'),
                     ('shield', 'shield', .5, 2.4, 'axe-mace'), ('obstruction', 'blocked', .5, 2.4, 'cancel'),
                     ('outside-reach', 'stationary', .5, 4.0, 'cancel'), ('reach-inside', 'stationary', .5, 3.15, 'attack'),
                     ('lost-target', 'interrupt', .5, 2.4, 'cancel-follow-up'), ('correction', 'correction', .5, 2.4, 'cancel-follow-up'),
                     ('silent-ownership', 'ownership', .5, 2.4, 'attack'),
                     ('pearlcatch-owner', 'pearl-ownership', .5, 2.4, 'cancel'), ('client-stall', 'stationary', .5, 2.4, 'attack'),
                     ('reduced-tps', 'slow-tps', .5, 2.4, 'attack')]
            if self.args.quick:
                cases = [case for case in cases if case[0] in ['stationary', 'shield', 'correction']]
            for name, mode, x, z, expect in cases:
                if self.args.cases and name not in self.args.cases.split(','):
                    continue
                self.trial(name, mode, x=x, z=z, expect=expect, stall=name == 'client-stall')
            if not self.args.quick:
                profile_started = time.perf_counter_ns()
                self.profile(50, 15)
                if self.args.latency_cases != 'none':
                    # A cached player-list ping from direct loopback is not this profile's RTT.
                    ready = False
                    try:
                        self.wait(lambda: all(self.state(role).get('connected')
                                  and self.state(role).get('latencyUpdateReceivedNanos', 0) > profile_started
                                  and 60 <= self.state(role).get('latencyMs', 0) <= 350 for role in ['attacker', 'target']),
                                  90, 'fresh reported RTT under the measured latency profile')
                        ready = True
                    finally:
                        (self.output / 'latency-readiness.json').write_text(json.dumps({
                            'ready': ready, 'profile_started_nanos': profile_started, 'observed_nanos': time.perf_counter_ns(),
                            'attacker': self.state('attacker'), 'target': self.state('target')}, indent=2))
                latency = [('latency-vanilla', 'stationary', True, 2.4, 'attack'),
                           ('latency-stationary', 'stationary', False, 2.4, 'attack'),
                           ('latency-strafe', 'strafe', False, 2.0, 'attack'),
                           ('latency-shield', 'shield', False, 2.4, 'axe-mace')]
                for name, mode, baseline, z, expect in latency:
                    if not self.args.latency_cases or name in self.args.latency_cases.split(','):
                        self.trial(name, mode, baseline=baseline, z=z, expect=expect)
                self.profile(0, 0)
            if getattr(self.args, 'invalid_movement_controls', False):
                self.invalid_movement_controls()
            self.positive_control()
            self.summary['complete'] = True
        except Exception as failure:
            self.summary['blocker'] = str(failure)
            (self.output / 'failure.txt').write_text(traceback.format_exc())
            traceback.print_exc()
            if self.proxy and self.proxy.poll() is None and not self.summary.get('positive_control_attempted'):
                try:
                    self.positive_control()
                except Exception as control_failure:
                    self.summary['positive_control_blocker'] = str(control_failure)
        finally:
            (self.output / 'desktop-stop.txt').write_text('stop')
            if (self.output / 'task-name.txt').exists():
                cleanup_deadline = time.monotonic() + 30
                while not (self.output / 'desktop-complete.txt').exists() and time.monotonic() < cleanup_deadline:
                    time.sleep(.1)
                self.summary['desktop_cleanup_complete'] = (self.output / 'desktop-complete.txt').exists()
            if self.server and self.server.poll() is None:
                try:
                    self.server.stdin.write('stop\n')
                    self.server.stdin.flush()
                except (OSError, ValueError):
                    pass
                try:
                    self.server.wait(timeout=30)
                except subprocess.TimeoutExpired:
                    self.server.terminate()
                    self.server.wait(timeout=15)
            if self.proxy:
                self.proxy.terminate()
                self.proxy.wait(timeout=10)
            if self.resource_monitor:
                self.resource_monitor.close()
            self.summary['owned_server_stopped'] = self.server is None or self.server.poll() is not None
            self.summary['owned_relay_stopped'] = self.proxy is None or self.proxy.poll() is not None
            self.summary['passive_log_receipts'] = {role: self.json_file(self.output / role / 'passive-log.json')
                                                    for role in ('attacker', 'target')}
            self.summary['server_log_receipt'] = self.json_file(self.commands.parent / 'server-passive-log.json')
            for name in ['logs', 'plugins', 'server.properties', 'permissions.yml', 'ops.json', 'bukkit.yml', 'spigot.yml', 'config']:
                source = self.server_dir / name
                target = self.output / 'server' / name
                if source.is_dir():
                    shutil.copytree(source, target, ignore=shutil.ignore_patterns('*.jar', '*.gz', 'spark', 'bStats'), dirs_exist_ok=True)
                elif source.exists():
                    target.parent.mkdir(parents=True, exist_ok=True)
                    shutil.copy2(source, target)
            self.summary['observation_files'] = sorted(file.name for file in self.commands.parent.glob('observations-*.tsv')
                                                       if file.name not in getattr(self, 'previous_observations', set()))
            task = self.output / 'task-name.txt'
            if task.exists():
                subprocess.run(['schtasks', '/Delete', '/TN', task.read_text(encoding='utf-8-sig').strip(), '/F'], capture_output=True)
            self.summary['exe_unchanged'] = self.summary['exe_sha256'] == hashlib.sha256(pathlib.Path(self.args.exe).read_bytes()).hexdigest()
            self.summary['driver_source_changes'] = [record['path'] for record in self.summary['driver_sources']
                if not (REPO / record['path']).exists()
                or hashlib.sha256((REPO / record['path']).read_bytes()).hexdigest() != record['sha256']]
            for records, key in [('inputs', 'input_changes'), ('configuration_inputs', 'configuration_changes')]:
                self.summary[key] = [record['path'] for record in self.summary[records]
                    if not (REPO / record['path']).exists()
                    or hashlib.sha256((REPO / record['path']).read_bytes()).hexdigest() != record['sha256']]
            self.summary['finished_utc'] = time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime())
            (self.output / 'summary.json').write_text(json.dumps(self.summary, indent=2))
            print(json.dumps(self.summary, indent=2), flush=True)
        return self.summary['complete']


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--name', required=True)
    parser.add_argument('--anticheat', choices=['grim', 'ncp'], default='grim')
    parser.add_argument('--exe', default=str(REPO / 'launcher/dist/MatictfLauncher.exe'))
    parser.add_argument('--quick', action='store_true')
    parser.add_argument('--manual-aim', action='store_true',
                        help='Independent scripted camera input for the manual-aim production build')
    parser.add_argument('--server-heap', default='768M',
                        help='Dedicated-server heap for timing-stable local verification')
    parser.add_argument('--cases', help='Comma-separated module cases for an explicitly partial diagnostic run')
    parser.add_argument('--baseline-cases', help='Select scripted vanilla cases for a partial diagnostic; none skips them')
    parser.add_argument('--latency-cases', help='Select latency cases for a partial diagnostic; none skips them')
    parser.add_argument('--baseline-weapon', choices=['mace', 'axe'], default='mace',
                        help='A single-variable vanilla movement diagnostic; final matrices use mace')
    parser.add_argument('--drop-mode', choices=['supported', 'teleport', 'walk'], default='supported',
                        help='Remove a grounded launch platform, or reproduce the historical airborne teleport')
    parser.add_argument('--recover-movement', action='store_true',
                         help='Reconnect after a recorded NCP movement failure to exercise later cases; failures remain recorded')
    parser.add_argument('--remove-production-hooks', action='store_true',
                        help='Diagnostic vanilla control after EXE attachment; never a production compatibility matrix')
    parser.add_argument('--platform-input', action='store_true',
                         help='One ordinary grounded input tick before support removal; record the natural stop')
    parser.add_argument('--matched-pose', action='store_true',
                         help='Use yaw zero for every platform tap, then restore the case look before the drop')
    parser.add_argument('--ncp-model', help='Receipt for a local NCP model candidate in a separately copied test server')
    parser.add_argument('--invalid-movement-controls', action='store_true',
                        help='Explicit partial negative check: inject invalid movement; ordinary flags remain failed acceptance')
    arguments = parser.parse_args()
    if arguments.remove_production_hooks and (arguments.cases != 'none' or arguments.latency_cases != 'none'):
        parser.error('The removed-hook control requires --cases none --latency-cases none')
    sys.exit(0 if Run(arguments).run() else 1)
