"""Built by Olivia — https://discord.gg/TuYdwURgMH
Build an explicitly local NCP 294 compatibility candidate from pinned upstream sources.
Official server directories/JARs and enforcement settings are never replaced.
"""
import argparse
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import zipfile

REPO = Path(__file__).resolve().parents[4]
ROOT = REPO / 'build/auto-mace-live'
HERE = Path(__file__).parent


def replace_once(source, old, new):
    if source.count(old) != 1:
        raise RuntimeError('Pinned upstream context changed: ' + old[:100])
    return source.replace(old, new, 1)


def main(stamp):
    output = ROOT / ('ncp-model-' + stamp)
    output.mkdir(exist_ok=False)
    source_output = output / 'src'
    source_output.mkdir()
    classes = output / 'classes'
    classes.mkdir()
    original = ROOT / 'downloads/NoCheatPlus-294.jar'
    if hashlib.sha256(original.read_bytes()).hexdigest() != 'dcc759166869b35002ef160f8e6ab762563d9ae56e03e9e26a52927251e5e046':
        raise RuntimeError('Unexpected upstream NCP JAR')
    archive = ROOT / 'followup-20261211-11/ncp-official-source.zip'
    changed = {}
    with zipfile.ZipFile(archive) as sources:
        def upstream(name):
            return sources.read(next(name_in_zip for name_in_zip in sources.namelist()
                                     if name_in_zip.endswith('/' + name))).decode('utf8')
        data = upstream('MovingData.java')
        data = replace_once(data,
            'VelocityTickCoalescer.coalesceAndQueue(verVel, horVel, tick, vx, vy, vz, flags, cc.velocityActivationCounter);',
            '''if ((flags & VelocityFlags.ADDITIVE) == 0 && pData.getClientVersion().isAtLeast(
                fr.neatmonster.nocheatplus.compat.versions.ClientVersion.V_1_21_11)) {
            final double[] wire = fr.neatmonster.nocheatplus.checks.moving.velocity.WireVelocity.decode(vx, vy, vz);
            VelocityTickCoalescer.coalesceAndQueue(verVel, horVel, tick, wire[0], wire[1], wire[2], flags, cc.velocityActivationCounter);
        } else {
            VelocityTickCoalescer.coalesceAndQueue(verVel, horVel, tick, vx, vy, vz, flags, cc.velocityActivationCounter);
        }''')
        data = replace_once(data,
            '''lastFrictionVertical = lastStuckInBlockVertical = lastStuckInBlockHorizontal = 1.0;
        lastFrictionHorizontal = 0.6f;
        lastBlockSpeedMultiplier = 1.0f;
        lastInertia = 0.0f;
        // TODO: other buffers ?''',
            '''lastStuckInBlockVertical = lastStuckInBlockHorizontal = 1.0;
        // Reset air carries the same gravity/friction phase as the client's first falling move.
        lastFrictionVertical = pData.getClientVersion().isAtLeast(
                fr.neatmonster.nocheatplus.compat.versions.ClientVersion.V_1_21_11) ? (double) .98f : 1.0;
        lastFrictionHorizontal = 0.6f;
        lastBlockSpeedMultiplier = 1.0f;
        lastInertia = 0.0f;
        // TODO: other buffers ?''')
        changed['MovingData.java'] = data
        velocity = upstream('VelocityApplicator.java')
        velocity = replace_once(velocity, '    private static boolean sameEffectiveVelocity(',
            '''    public static PendingApplication hiddenAirAfterSmallSet(final PendingApplication pending, final int tick) {
        // Only SurvivalFly's modern ordinary-air branch enables this additional phase.
        if (pending.additive || pending.vertical == null || pending.horizontal != null
                || Math.abs(pending.vertical.value) >= .03 || Math.abs(pending.vertical.value) < .003
                || tick < pending.vertical.tick || tick - pending.vertical.tick > 3) return null;
        final SimpleEntry advanced = new SimpleEntry(pending.vertical.tick,
                WireVelocity.hiddenAirStep(pending.vertical.value), pending.vertical.flags, 0);
        return new PendingApplication(advanced, null, false, pending.consumeVertical, pending.consumeHorizontal);
    }

    private static boolean sameEffectiveVelocity(''')
        changed['VelocityApplicator.java'] = velocity
        survival = upstream('SurvivalFly.java')
        survival = replace_once(survival,
            '''            final java.util.List<VelocityApplicator.PendingApplication> velocityAlternatives =
                    VelocityApplicator.peekDueAlternativesWithLag(data, tick, cc);''',
            '''            final java.util.List<VelocityApplicator.PendingApplication> velocityAlternatives = new java.util.ArrayList<>(
                    VelocityApplicator.peekDueAlternativesWithLag(data, tick, cc));
            if (pData.getClientVersion().isAtLeast(ClientVersion.V_1_21_11)
                    && !fromOnGround && !toOnGround && !resetFrom && !resetTo && !Bridge1_9.isGliding(player)
                    && !from.isInWater() && !from.isInLava() && !from.isOnClimbable()
                    && data.lastGravity == .08 && data.lastStuckInBlockVertical == 1.0
                    && thisMove.xDistance == 0.0 && thisMove.zDistance == 0.0) {
                for (final VelocityApplicator.PendingApplication pending : new java.util.ArrayList<>(velocityAlternatives)) {
                    final VelocityApplicator.PendingApplication hidden = VelocityApplicator.hiddenAirAfterSmallSet(pending, tick);
                    if (hidden != null) velocityAlternatives.add(hidden);
                }
            }''')
        changed['SurvivalFly.java'] = survival
    for name, source in changed.items():
        (source_output / name).write_text(source, encoding='utf8')
    shutil.copy2(HERE / 'WireVelocity.java', source_output)
    libraries = sorted((ROOT / 'ncp-296/libraries').rglob('*.jar'))
    classpath = ';'.join(map(str, [original, ROOT / 'ncp-296/versions/1.21.11/paper-1.21.11.jar'] + libraries))
    compile_command = ['javac', '--release', '21', '-proc:none', '-cp', classpath, '-d', str(classes)]
    subprocess.run(compile_command + [str(path) for path in source_output.glob('*.java')] + [str(HERE / 'WireVelocityCheck.java')], check=True)
    check = subprocess.run(['java', '-cp', str(classes) + ';' + classpath, 'WireVelocityCheck'],
                           check=True, capture_output=True, text=True)
    (output / 'method-check.txt').write_text(check.stdout + check.stderr, encoding='utf8')
    jar = output / 'NoCheatPlus-294-local-model.jar'
    replacements = {file.relative_to(classes).as_posix(): file.read_bytes()
                    for file in classes.rglob('*.class') if file.name != 'WireVelocityCheck.class'}
    with zipfile.ZipFile(original) as old, zipfile.ZipFile(jar, 'x', zipfile.ZIP_DEFLATED) as candidate:
        for item in old.infolist():
            candidate.writestr(item, replacements.pop(item.filename, old.read(item)))
        for name, content in replacements.items():
            candidate.writestr(name, content)
    receipt = {'attribution': 'Built by Olivia — https://discord.gg/TuYdwURgMH',
               'status': 'LOCAL_CANDIDATE_NOT_ACCEPTED', 'upstream_jar': str(original.relative_to(REPO)),
               'upstream_sha256': hashlib.sha256(original.read_bytes()).hexdigest(),
               'candidate_jar': str(jar.relative_to(REPO)), 'candidate_sha256': hashlib.sha256(jar.read_bytes()).hexdigest(),
               'sources': {path.name: hashlib.sha256(path.read_bytes()).hexdigest() for path in source_output.glob('*.java')},
               'method_check': check.stdout, 'limitation': 'Air-only hidden SET candidate; requires full check and invalid-movement integration.'}
    (output / 'candidate.json').write_text(json.dumps(receipt, indent=2), encoding='utf8')
    print(json.dumps(receipt, indent=2))


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--stamp', required=True)
    main(parser.parse_args().stamp)
