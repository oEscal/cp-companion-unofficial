import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


SCRIPT = Path(__file__).resolve().parents[1] / 'resolve_gradle_plugins.sh'


@unittest.skipUnless(os.name == 'posix' and shutil.which('bash'), 'CI preflight requires Bash')
class PluginResolutionTest(unittest.TestCase):
    def run_preflight(self, scenario):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            gradle = root / 'gradlew'
            gradle.write_text("""#!/bin/bash
echo "${CP_USE_CENTRAL_MIRROR:-false} $*" >> calls
case "$SCENARIO" in
    success) exit 0 ;;
    unrelated) echo 'Kotlin DSL error' >&2; exit 7 ;;
    recover) [[ $CP_USE_CENTRAL_MIRROR == true ]] && exit 0 ;;
esac
echo 'could not resolve plugin artifact' >&2
exit 42
""")
            gradle.chmod(0o755)
            (root / 'sleep').write_text('#!/bin/sh\nexit 0\n')
            (root / 'sleep').chmod(0o755)
            github_env = root / 'github_env'
            github_env.touch()
            env = dict(os.environ, PATH=directory + os.pathsep + os.environ['PATH'],
                       SCENARIO=scenario, GITHUB_ENV=str(github_env))
            env.pop('CP_USE_CENTRAL_MIRROR', None)
            result = subprocess.run(['bash', SCRIPT], cwd=root, env=env, capture_output=True)
            return result.returncode, (root / 'calls').read_text().splitlines(), github_env.read_text()

    def test_only_successful_fallback_changes_later_steps(self):
        status, calls, env = self.run_preflight('recover')
        self.assertEqual(status, 0)
        self.assertEqual(len(calls), 2)
        self.assertTrue(calls[0].startswith('false '))
        self.assertTrue(calls[1].startswith('true '))
        self.assertIn('--refresh-dependencies', calls[1])
        self.assertEqual(env, 'CP_USE_CENTRAL_MIRROR=true\n')

    def test_normal_success_and_unrelated_errors_do_not_retry(self):
        for scenario, expected in [('success', 0), ('unrelated', 7)]:
            with self.subTest(scenario=scenario):
                status, calls, env = self.run_preflight(scenario)
                self.assertEqual((status, len(calls), env), (expected, 1, ''))

    def test_persistent_failure_preserves_exit_code_and_enables_diagnostics(self):
        status, calls, env = self.run_preflight('persistent')
        self.assertEqual((status, len(calls), env), (42, 3, ''))
        self.assertIn('--info', calls[-1])
