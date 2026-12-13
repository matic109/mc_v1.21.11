"""Built by Olivia — https://discord.gg/TuYdwURgMH

Prepare isolated loopback servers without touching retained PearlCatch evidence.
"""
import hashlib
import json
import pathlib
import shutil
import urllib.request

REPO = pathlib.Path(__file__).resolve().parents[3]
ROOT = REPO / 'build/auto-mace-live'
DOWNLOADS = ROOT / 'downloads'


def download(url, name, expected=None, algorithm='sha256'):
    path = DOWNLOADS / name
    if not path.exists():
        with urllib.request.urlopen(url, timeout=60) as source, path.open('wb') as target:
            shutil.copyfileobj(source, target)
    digest = hashlib.new(algorithm, path.read_bytes()).hexdigest()
    if expected and digest != expected:
        raise RuntimeError(f'Official artifact hash mismatch: {name}')
    return {'url': url, 'file': str(path.relative_to(REPO)), 'size': path.stat().st_size,
            'sha256': hashlib.sha256(path.read_bytes()).hexdigest(), algorithm: digest}


def main():
    DOWNLOADS.mkdir(parents=True, exist_ok=True)
    evidence = ROOT / 'official-metadata'
    evidence.mkdir(exist_ok=True)
    for name, url in [
        ('grim-U78MQ1Y4.json', 'https://api.modrinth.com/v2/version/U78MQ1Y4'),
        ('ncp-294.json', 'https://ci.codemc.io/job/Updated-NoCheatPlus/job/Updated-NoCheatPlus/294/api/json'),
        ('protocollib-dev.json', 'https://api.github.com/repos/dmulloy2/ProtocolLib/releases/tags/dev-build'),
    ]:
        if not (evidence / name).exists():
            with urllib.request.urlopen(url, timeout=60) as response:
                (evidence / name).write_bytes(response.read())
    pinned = [
        ('https://fill-data.papermc.io/v1/objects/5ffef465eeeb5f2a3c23a24419d97c51afd7dbb4923ff42df9a3f58bba1ccfba/paper-1.21.11-132.jar',
         'paper-1.21.11-132.jar', '5ffef465eeeb5f2a3c23a24419d97c51afd7dbb4923ff42df9a3f58bba1ccfba', 'sha256'),
        ('https://cdn.modrinth.com/data/LJNGWSvH/versions/U78MQ1Y4/grimac-bukkit-2.3.75-2168f82.jar',
         'grimac-bukkit-2.3.75-2168f82.jar', '0db2e02506d9d30470bdb10ad80111698a3847c4fbea3433546d772a0bf3da7772cc3cc65c2f7664cbe5ebed24c23042e0e75eb45bdac29a51fb94e61db32267', 'sha512'),
        ('https://ci.codemc.io/job/Updated-NoCheatPlus/job/Updated-NoCheatPlus/294/artifact/target/NoCheatPlus.jar',
         'NoCheatPlus-294.jar', None, 'sha256'),
        ('https://github.com/dmulloy2/ProtocolLib/releases/download/dev-build/ProtocolLib-Spigot.jar',
         'ProtocolLib-Spigot-20261208.jar', '66dfd1a5a6be39f13a36318953e647dcf45d5baaf04c9e8b9c4d8fdcc039aab3', 'sha256'),
    ]
    records = []
    for url, name, expected, algorithm in pinned:
        previous = REPO / 'build/pearl-anticheat-check/downloads' / name
        if previous.exists() and not (DOWNLOADS / name).exists():
            shutil.copy2(previous, DOWNLOADS / name)
        records.append(download(url, name, expected, algorithm))
    for mode, port in [('grim', 25619), ('ncp', 25629)]:
        server = ROOT / mode
        plugins = server / 'plugins'
        plugins.mkdir(parents=True, exist_ok=True)
        for name in (['grimac-bukkit-2.3.75-2168f82.jar'] if mode == 'grim' else
                     ['NoCheatPlus-294.jar', 'ProtocolLib-Spigot-20261208.jar']):
            if not (plugins / name).exists():
                shutil.copy2(DOWNLOADS / name, plugins / name)
        # Reuse already accepted local EULA and cached official Paper libraries.
        old = REPO / 'build/pearl-anticheat-check/server'
        if not (server / 'eula.txt').exists():
            shutil.copy2(old / 'eula.txt', server / 'eula.txt')
        for directory in ['libraries', 'versions', 'cache']:
            if (old / directory).exists() and not (server / directory).exists():
                shutil.copytree(old / directory, server / directory)
        properties = server / 'server.properties'
        if not properties.exists():
            properties.write_text('\n'.join([
                'server-ip=127.0.0.1', f'server-port={port}', 'online-mode=false',
                'enforce-secure-profile=false', 'enable-rcon=false', 'enable-query=false',
                'spawn-protection=0', 'level-name=macecheck', 'level-type=minecraft:flat',
                'generator-settings={"layers":[{"block":"minecraft:bedrock","height":1},{"block":"minecraft:stone","height":3}],"biome":"minecraft:plains"}',
                'generate-structures=false', 'gamemode=survival', 'difficulty=normal',
                'view-distance=3', 'simulation-distance=3', 'max-players=2',
                'enable-status=false', 'max-tick-time=60000',
                'motd=Isolated AutoMace verification', 'pvp=true', 'allow-flight=false',
            ]) + '\n', encoding='ascii')
    (ROOT / 'artifacts.json').write_text(json.dumps(records, indent=2), encoding='utf8')
    print(json.dumps(records, indent=2))


if __name__ == '__main__':
    main()
