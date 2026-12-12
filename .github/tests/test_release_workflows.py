"""Exercise release asset validation and retry source checks without network access."""

import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import textwrap
import unittest

ROOT = Path(__file__).resolve().parents[2]


def step_script(workflow, step):
    text = (ROOT / '.github/workflows' / workflow).read_text()
    body = text.split(f'- name: {step}\n', 1)[1].split('        run: |\n', 1)[1]
    lines = []
    for line in body.splitlines():
        if line and not line.startswith('          '):
            break
        lines.append(line[10:])
    return '\n'.join(lines)


class ReleaseWorkflowsTest(unittest.TestCase):
    def test_nuget_cache_tracks_sdk_and_dependencies_without_writing_on_pull_requests(self):
        text = (ROOT / '.github/workflows/reusable-desktop-windows.yml').read_text()
        writable = text.split('      - name: Cache NuGet packages\n', 1)[1].split('      - name:', 1)[0]
        read_only = text.split('      - name: Restore NuGet packages (read-only)\n', 1)[1].split('      - name:', 1)[0]
        self.assertIn('if: ${{ !inputs.cache-read-only }}', writable)
        self.assertIn('uses: actions/cache@', writable)
        self.assertIn('if: inputs.cache-read-only', read_only)
        self.assertIn('uses: actions/cache/restore@', read_only)
        self.assertEqual(writable.split('key: ')[1].strip(), read_only.split('key: ')[1].strip())
        for cache in (writable, read_only):
            self.assertIn('path: ~/.nuget/packages', cache)
            self.assertIn('runner.os', cache)
            self.assertIn('runner.arch', cache)
            self.assertIn("hashFiles('metro-wv2-helper/global.json', 'metro-wv2-helper/**/*.csproj')", cache)
            self.assertNotIn('restore-keys:', cache)
        self.assertIn('dotnet run --project tests/LoginCompletion.Tests.csproj', text)

    def test_failed_publication_retains_packages_for_retry(self):
        for workflow, job, step in (
            ('release.yml', 'cleanup-artifacts', 'Delete artifacts from this run'),
        ):
            text = (ROOT / '.github/workflows' / workflow).read_text()
            condition = re.search(rf'(?ms)^  {job}:\n.*?^    if: ([^\n]+)$', text)[1]
            script = step_script(workflow, step)
            for failed_result in ('failure', 'cancelled', 'skipped'):
                with self.subTest(workflow=workflow, result=failed_result), tempfile.TemporaryDirectory() as directory:
                    root = Path(directory)
                    package = root / 'package'
                    package.write_bytes(b'successful build output')
                    gh = root / 'gh'
                    gh.write_text(textwrap.dedent('''\
                        #!/bin/bash
                        if [[ " $* " == *" --method DELETE "* || "$1 $2" == 'release delete' ]]; then
                          rm -f "$PACKAGE"
                        elif [[ "$1 $2" == 'release view' ]]; then
                          test -f "$PACKAGE"
                        else
                          echo 123
                        fi
                        '''))
                    gh.chmod(0o755)
                    for publication in (failed_result, 'success'):
                        guard = condition.replace('always()', 'true').replace(
                            'needs.prepare.outputs.should-release', "'true'"
                        ).replace('needs.publish.result', repr(publication))
                        result = subprocess.run(
                            ['bash', '-c', f'if [[ {guard} ]]; then\n{script}\nfi'],
                            cwd=root, capture_output=True, text=True, env={
                                **os.environ, 'PATH': f'{root}:{os.environ["PATH"]}',
                                'PACKAGE': str(package), 'GITHUB_REPOSITORY': 'test/repo',
                                'GITHUB_RUN_ID': '123', 'STAGING_RELEASE_TAG': 'tester-package-staging',
                            },
                        )
                        self.assertEqual(0, result.returncode, result.stderr)
                        self.assertEqual(publication != 'success', package.exists())
                        if package.exists():
                            self.assertEqual(b'successful build output', package.read_bytes())

    def test_stable_release_requires_and_checksums_ipa(self):
        script = step_script('release.yml', 'Validate and checksum release assets')
        assets = [
            'Metrolist.apk',
            'Metrolist-foss.apk',
            'Metrolist-KMP-mapping.txt',
            'metrolist-desktop-native-windows-x64-14.0.0.zip',
            'Metrolist-Desktop-Windows-arm64.zip',
            'metrolist-installer-windows-x64-14.0.0.exe',
            'metrolist-desktop-native-linux-x64-14.0.0.AppImage',
            'metrolist-desktop-linux-arm64-14.0.0.AppImage',
            'metrolist-desktop-macos-arm64-14.0.0.dmg',
            'metrolist-desktop-macos-x64-14.0.0.dmg',
        ]
        for include_ipa in (False, True):
            with self.subTest(include_ipa=include_ipa), tempfile.TemporaryDirectory() as directory:
                output = Path(directory) / 'release-assets'
                output.mkdir()
                (Path(directory) / 'scripts').symlink_to(ROOT / 'scripts')
                for name in assets + (['Metrolist.ipa'] if include_ipa else []):
                    (output / name).write_bytes(b'package')
                result = subprocess.run(
                    ['bash', '-c', script], cwd=directory,
                    env={**os.environ, 'APP_VERSION': '14.0.0', 'GITHUB_REPOSITORY': 'MetrolistGroup/Metrolist'},
                    capture_output=True, text=True,
                )
                self.assertEqual(result.returncode == 0, include_ipa, result.stderr)
                if include_ipa:
                    sums = (output / 'SHA256SUMS').read_text()
                    self.assertIn('Metrolist.ipa', sums)
                    self.assertIn('Metrolist-with-Google-Cast.apk', sums)
                    self.assertIn('metrolist-altstore.json', sums)
                else:
                    self.assertIn('Missing release asset: release-assets/Metrolist.ipa', result.stderr)

    def test_foss_build_uses_committed_lastfm_properties(self):
        release = (ROOT / '.github/workflows/release.yml').read_text()
        foss_job = release.split('  android-foss:\n', 1)[1].split('\n  # ', 1)[0]
        for secret in ('LASTFM_API_KEY', 'LASTFM_SECRET'):
            self.assertNotIn(secret, foss_job)

        build = (ROOT / '.github/workflows/reusable-android-build.yml').read_text()
        for step_name in ('Validate build configuration', 'Build Android'):
            step = build.split(f'      - name: {step_name}\n', 1)[1].split('        run: |\n', 1)[0]
            for secret in ('LASTFM_API_KEY', 'LASTFM_SECRET'):
                self.assertIn(
                    f"{secret}: ${{{{ inputs.variant != 'foss' && secrets.{secret} || '' }}}}",
                    step,
                )

        dispatch = (ROOT / '.github/workflows/build-android.yml').read_text()
        self.assertIn("inputs.variant != 'foss' && secrets.LASTFM_API_KEY", dispatch)
        self.assertIn("inputs.variant != 'foss' && secrets.LASTFM_SECRET", dispatch)

        gradle = (ROOT / 'shared/build.gradle.kts').read_text()
        self.assertIn('rootProject.file("lastfm.properties")', gradle)
        self.assertIn('if (isFossTask) committedLastFmKey else lastFmKey', gradle)
        self.assertIn('if (isFossTask) committedLastFmSecret else lastFmSecret', gradle)

        properties = (ROOT / 'lastfm.properties').read_text()
        for name in ('LASTFM_API_KEY', 'LASTFM_SECRET'):
            value = re.search(rf'(?m)^{name}=(\S+)$', properties)
            self.assertIsNotNone(value, f'{name} must be committed for reproducible FOSS builds')
            self.assertEqual(32, len(value[1]))

        script = step_script('reusable-android-build.yml', 'Validate build configuration')
        with tempfile.TemporaryDirectory() as directory:
            for variant, expected in (('foss', 0), ('release', 1)):
                with self.subTest(variant=variant):
                    result = subprocess.run(
                        ['bash', '-c', script], cwd=ROOT, capture_output=True, text=True,
                        env={
                            **os.environ,
                            'BUILD_VARIANT': variant,
                            'APP_VERSION_OVERRIDE': '',
                            'UPLOAD_SENTRY': 'false',
                            'LASTFM_API_KEY': '',
                            'LASTFM_SECRET': '',
                            'LYPRIO_BASE_URL': '',
                            'LYPRIO_HMAC_KEY': '',
                            'GITHUB_OUTPUT': str(Path(directory) / 'output'),
                        },
                    )
                    self.assertEqual(expected, result.returncode, result.stderr)


if __name__ == '__main__':
    unittest.main()
