#!/usr/bin/env python3
"""Verify native-build artifacts and publish immutable FFmpeg cache assets."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]


def gh(*arguments):
    return subprocess.check_output(['gh', *map(str, arguments)], text=True)


def digest(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def checksum(path, name):
    match = re.fullmatch(r'([0-9a-f]{64})  ' + re.escape(name) + r'\n?', path.read_text(encoding='ascii'))
    if not match:
        raise ValueError(f'Invalid SHA-256 file for {name}')
    return match[1]


def publish(tag, directory, repository):
    config = json.loads((ROOT / 'scripts/ffmpeg/config.json').read_text())
    match = re.fullmatch(r'ffmpeg-' + re.escape(config['version']) + r'-([0-9a-f]{64})', tag)
    if not match:
        raise ValueError('Refusing to publish outside the pinned FFmpeg cache tag')
    release = json.loads(gh('api', f'repos/{repository}/releases/tags/{tag}'))
    if not release['prerelease'] or release['draft']:
        raise ValueError('FFmpeg cache publication requires a published prerelease')
    assets = {asset['name']: asset for asset in release['assets']}
    if len(assets) != len(release['assets']):
        raise ValueError('Duplicate release asset names')
    # GitHub can leave an empty starter asset after a failed upload.
    incomplete = {name: asset for name, asset in assets.items() if asset.get('state') == 'starter'}
    if any(asset.get('size') != 0 for asset in incomplete.values()):
        raise ValueError('Refusing to replace a nonempty incomplete release asset')
    assets = {name: asset for name, asset in assets.items() if name not in incomplete}
    expected = {}
    allowed = set()
    for platform in config['platforms']:
        stem = f'ffmpeg-{config["preset"]}-{platform}-{match[1]}'
        expected[platform] = (stem + '-sources.zip', stem + '.jar')
        allowed.add(platform + '.ready')
        for name in expected[platform]:
            allowed.update((name, name + '.sha256'))
    for path in directory.iterdir():
        if path.name not in allowed or path.is_symlink() or not path.is_file():
            raise ValueError(f'Unexpected build artifact: {path.name}')

    with tempfile.TemporaryDirectory() as temporary:
        remote = Path(temporary)

        def download(name):
            target = remote / name
            if not target.exists():
                gh('release', 'download', tag, '--repo', repository, '--pattern', name, '--dir', remote)
            return target

        def remote_digest(name):
            if assets[name].get('size') == 0:
                raise ValueError(f'Empty cached archive: {name}')
            value = assets[name].get('digest') or ''
            if re.fullmatch(r'sha256:[0-9a-f]{64}', value):
                return value.removeprefix('sha256:')
            return digest(download(name))

        operations = []
        for platform, names in expected.items():
            receipt = directory / (platform + '.ready')
            if not receipt.is_file() or receipt.read_text(encoding='ascii').strip() != tag:
                raise ValueError(f'Missing or stale build receipt for {platform}')
            for name in names:
                binary = directory / name
                sums = directory / (name + '.sha256')
                if binary.exists() != sums.exists():
                    raise ValueError(f'Incomplete build output for {name}')
                if binary.exists():
                    expected_digest = checksum(sums, name)
                    if digest(binary) != expected_digest:
                        raise ValueError(f'Build artifact checksum mismatch for {name}')
                else:
                    if name not in assets:
                        raise ValueError(f'Missing cached asset for {name}')
                    expected_digest = remote_digest(name)
                    if sums.name in assets:
                        sums = download(sums.name)
                    else:
                        sums = remote / sums.name
                        sums.write_text(f'{expected_digest}  {name}\n', encoding='ascii')
                orphan = None
                upload_binary = None
                upload_sums = None
                if name in assets:
                    if remote_digest(name) != expected_digest:
                        raise ValueError(f'Refusing to overwrite an existing asset with a different checksum: {name}')
                    if sums.name in assets:
                        if checksum(download(sums.name), name) != expected_digest:
                            raise ValueError(f'Existing checksum does not match the published asset: {sums.name}')
                    else:
                        upload_sums = sums
                else:
                    upload_binary = binary
                    upload_sums = sums
                    if sums.name in assets:
                        orphan = sums.name
                operations.append((name, upload_binary, upload_sums, orphan))

        uploads = 0
        for name, binary, sums, orphan in operations:
            if orphan:
                current = json.loads(gh('api', f'repos/{repository}/releases/tags/{tag}'))
                current_assets = {asset['name']: asset for asset in current['assets']}
                if name in current_assets and current_assets[name].get('state') != 'starter':
                    raise ValueError(f'Cache changed during orphan recovery; retry publication: {name}')
                if orphan in current_assets:
                    gh('api', '-X', 'DELETE', f'repos/{repository}/releases/assets/{int(current_assets[orphan]["id"])}')
            # A completed binary is immutable; its checksum can be completed on a later retry.
            for path in (binary, sums):
                if path is not None:
                    if path.name in incomplete:
                        identifier = int(incomplete[path.name]['id'])
                        current = json.loads(gh('api', f'repos/{repository}/releases/assets/{identifier}'))
                        if current.get('state') != 'starter' or current.get('size') != 0:
                            raise ValueError(f'Cache changed during incomplete upload recovery: {path.name}')
                        gh('api', '-X', 'DELETE', f'repos/{repository}/releases/assets/{identifier}')
                    gh('release', 'upload', tag, path, '--repo', repository)
                    print(f'Published {path.name}', flush=True)
                    uploads += 1
        print(f'Verified all six platform caches; uploaded {uploads} new assets')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--tag', required=True)
    parser.add_argument('--artifacts', type=Path, required=True)
    parser.add_argument('--repository', default=os.environ.get('GITHUB_REPOSITORY', 'MetrolistGroup/Metrolist'))
    args = parser.parse_args()
    publish(args.tag, args.artifacts, args.repository)
