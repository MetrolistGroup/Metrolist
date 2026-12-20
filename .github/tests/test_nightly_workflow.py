"""Check nightly build routing and publication without GitHub or signing credentials."""

import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import textwrap
import unittest

from test_release_workflows import step_script


class NightlyWorkflowTest(unittest.TestCase):
    def run_step(self, step, directory, **env):
        return subprocess.run(
            ['bash', '-c', step_script('nightly.yml', step)], cwd=directory,
            env={**os.environ, 'GITHUB_SHA': 'abcdef0123456789', 'GITHUB_RUN_NUMBER': '42',
                 'GITHUB_REPOSITORY': 'test/repo', 'GH_REPO': 'test/repo',
                 'RUNNER_TEMP': str(directory), 'APP_VERSION': '14.0.0+abcdef0', **env},
            capture_output=True, text=True,
        )

    def git(self, directory, *args, date='2026-06-02T00:00:00Z'):
        env = {**os.environ, 'GIT_AUTHOR_DATE': date, 'GIT_COMMITTER_DATE': date}
        return subprocess.check_output(['git', *args], cwd=directory, env=env, text=True).strip()

    def fake_gh(self, root, previous, release):
        bin_dir = root / 'bin'
        bin_dir.mkdir(exist_ok=True)
        gh = bin_dir / 'gh'
        gh.write_text(textwrap.dedent(f'''\
            #!/usr/bin/env bash
            if [[ "$3" == nightly ]]; then
              [[ -n "{previous}" ]] || exit 1
              printf '%s\\n' "{previous}"
            else
              [[ -n "{release}" ]] || exit 1
              printf '%s\\n' "{release}"
            fi
            '''))
        gh.chmod(0o755)
        return {'PATH': f'{bin_dir}:{os.environ["PATH"]}'}

    def test_notes_cover_previous_nightly_and_latest_release(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            self.git(root, 'init', '-q', '-b', 'main')
            self.git(root, 'config', 'user.email', 'nightly@example.invalid')
            self.git(root, 'config', 'user.name', 'Nightly test')
            self.git(root, 'commit', '-q', '--allow-empty', '-m', 'before release', date='2026-01-01T00:00:00Z')
            self.git(root, 'commit', '-q', '--allow-empty', '-m', 'after release')
            previous = self.git(root, 'rev-parse', 'HEAD')
            for index in range(52):
                self.git(root, 'commit', '-q', '--allow-empty', '-m', f'main change {index}')
            self.git(root, 'checkout', '-q', '-b', 'feature')
            self.git(root, 'commit', '-q', '--allow-empty', '-m', 'side branch detail')
            self.git(root, 'checkout', '-q', 'main')
            self.git(root, 'merge', '-q', '--no-ff', 'feature', '-m', 'merge feature')
            sha = self.git(root, 'rev-parse', 'HEAD')
            release = 'v1.0.0\t2026-06-01T00:00:00Z'
            notes_file = root / 'nightly-notes.md'

            def notes(previous_sha, release_info):
                bins = self.fake_gh(root, previous_sha, release_info)
                result = self.run_step('Write nightly notes', root, GITHUB_SHA=sha, **bins)
                self.assertEqual(0, result.returncode, result.stderr)
                return notes_file.read_text()

            text = notes(previous, release)
            self.assertTrue(text.startswith(f'Version 14.0.0+abcdef0, built from [{sha}](https://github.com/test/repo/commit/{sha})'))
            since_nightly, since_release = text.split('## Changes since previous nightly\n', 1)[1].split('## Changes since v1.0.0\n')
            self.assertEqual(50, len(re.findall(r'^\* ', since_nightly, re.MULTILINE)))
            self.assertIn('merge feature', since_nightly)
            self.assertNotIn('side branch detail', text)
            self.assertNotIn('after release', since_nightly)
            self.assertIn('Only the latest 50', since_release)

            # A previous build that is no longer in main's history is ignored.
            text = notes('f' * 40, release)
            self.assertNotIn('previous nightly', text)
            self.assertIn('## Changes since v1.0.0', text)
            self.assertIn('No changes.', notes(sha, ''))
            self.assertNotIn('## ', notes('', ''))

    def test_publication_replaces_old_assets_and_never_marks_latest(self):
        for existing in (False, True):
            with self.subTest(existing=existing), tempfile.TemporaryDirectory() as directory:
                root = Path(directory)
                self.git(root, 'init', '-q')
                self.git(root, 'config', 'user.email', 'nightly@example.invalid')
                self.git(root, 'config', 'user.name', 'Nightly test')
                self.git(root, 'commit', '-q', '--allow-empty', '-m', 'source')
                assets = ['Metrolist.apk',
                          'Metrolist-Desktop-linux-x64.AppImage',
                          'Metrolist-Desktop-windows.zip']
                (root / 'nightly-assets').mkdir()
                for name in assets:
                    (root / 'nightly-assets' / name).write_bytes(b'package')
                (root / 'artifacts/notes').mkdir(parents=True)
                (root / 'artifacts/notes/nightly-notes.md').write_text('Built from source\n')
                (root / 'state.json').write_text(json.dumps({
                    'exists': existing, 'assets': ['legacy.apk', 'obsolete.zip'] if existing else [],
                    'calls': [], 'draft': False,
                }))
                gh = root / 'gh'
                gh.write_text(textwrap.dedent('''\
                    #!/usr/bin/env python3
                    import json
                    from pathlib import Path
                    import sys

                    args = sys.argv[1:]
                    state = json.loads(Path('state.json').read_text())
                    state['calls'].append(args)
                    status = 0
                    if args[:2] == ['release', 'view']:
                        if not state['exists']:
                            status = 1
                        else:
                            print('\\n'.join(state['assets']))
                    elif args[:2] in (['release', 'create'], ['release', 'edit']):
                        assert '--prerelease' in args and '--latest=false' in args
                        state['exists'] = True
                        state['draft'] = '--draft=false' not in args
                        if not state['draft']:
                            assert len(state['assets']) == 3
                            assert '--notes-file' in args
                    elif args[:2] == ['release', 'delete-asset']:
                        assert state['draft']
                        state['assets'].remove(args[3])
                    elif args[:2] == ['release', 'upload']:
                        assert state['draft']
                        state['assets'] = [Path(p).name for p in args[3:] if not p.startswith('--')]
                    else:
                        raise AssertionError(args)
                    Path('state.json').write_text(json.dumps(state))
                    sys.exit(status)
                    '''))
                gh.chmod(0o755)
                result = self.run_step('Publish nightly prerelease', root, PATH=f'{root}:{os.environ["PATH"]}')
                self.assertEqual(0, result.returncode, result.stderr)
                state = json.loads((root / 'state.json').read_text())
                self.assertFalse(state['draft'])
                self.assertEqual(set(assets), set(state['assets']))
                calls = state['calls']
                if existing:
                    self.assertEqual(['legacy.apk', 'obsolete.zip'],
                                     [call[3] for call in calls if call[:2] == ['release', 'delete-asset']])
                else:
                    create = next(call for call in calls if call[:2] == ['release', 'create'])
                    self.assertIn('abcdef0123456789', create)
                self.assertIn('--target', calls[-1])
                self.assertIn('abcdef0123456789', calls[-1])
                self.assertIn('artifacts/notes/nightly-notes.md', calls[-1])
                self.assertIn('--draft=false', calls[-1])


if __name__ == '__main__':
    unittest.main()
