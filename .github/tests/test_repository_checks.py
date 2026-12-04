"""Ensure edits to repository checks and their tooling inputs trigger verification."""

from pathlib import Path
import unittest

WORKFLOW = Path(__file__).resolve().parents[1] / 'workflows/ci.yml'


class RepositoryChecksTest(unittest.TestCase):
    def test_arch_cache_belongs_to_builder_and_only_main_saves(self):
        workflow = (WORKFLOW.parent / 'verify-aur-package.yml').read_text()
        self.assertIn('GRADLE_USER_HOME: /home/builder/.gradle', workflow)
        self.assertIn('GRADLE_USER_HOME="$GRADLE_USER_HOME"', workflow)
        restore = workflow.split('- name: Restore builder Gradle cache', 1)[1].split('- name:', 1)[0]
        save = workflow.split('- name: Save builder Gradle cache', 1)[1]
        self.assertIn('uses: actions/cache/restore@', restore)
        self.assertIn('uses: actions/cache/save@', save)
        self.assertIn("github.event_name == 'push' && github.ref == 'refs/heads/main'", save)
        for cache in (restore, save):
            self.assertIn('/home/builder/.gradle/caches', cache)
            self.assertIn('/home/builder/.gradle/wrapper', cache)
            self.assertNotIn('configuration-cache', cache)
        self.assertIn('runner.os', restore)
        self.assertIn('runner.arch', restore)
        self.assertIn("'gradle/libs.versions.toml'", restore)
        self.assertLess(workflow.index('Give builder ownership'), workflow.index('Build local Arch package'))

    def test_packaging_entry_points_are_manual_only(self):
        for name in ('build-android.yml', 'build-desktop.yml', 'build-ios.yml',
                     'verify-aur-package.yml', 'verify-repository-checks.yml'):
            workflow = (WORKFLOW.parent / name).read_text()
            events = workflow.split('on:\n', 1)[1].split('\nconcurrency:', 1)[0]
            self.assertIn('  workflow_dispatch:', events)
            self.assertNotRegex(events, r'(?m)^  (push|pull_request):')
            self.assertNotIn('uses: ./.github/actions/ci-changes', workflow)
        flatpak = (WORKFLOW.parent / 'verify-repository-checks.yml').read_text()
        self.assertIn('flatpak-builder --show-manifest', flatpak)
        self.assertIn('make --dry-run flatpak-deps flatpak-build flatpak-install flatpak-bundle', flatpak)
        self.assertIn('python3 scripts/check_translation_mechanics.py', WORKFLOW.read_text())

if __name__ == '__main__':
    unittest.main()
