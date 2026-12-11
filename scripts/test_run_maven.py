import os
from pathlib import Path
import unittest
from unittest.mock import patch

from run_maven import run_maven


class FakeProcess:
    def __init__(self, lines: list[str], returncode: int):
        self.stdout = iter(lines)
        self.returncode = returncode

    def wait(self) -> int:
        return self.returncode


class RunMavenTest(unittest.TestCase):
    def run_with_outputs(self, outputs: list[tuple[list[str], int]], arguments: list[str]):
        calls: list[list[str]] = []

        def fake_popen(command, **kwargs):
            if len(calls) >= len(outputs):
                raise AssertionError(f'unexpected retry: {command}')
            calls.append(command)
            return FakeProcess(*outputs[len(calls) - 1])

        with patch.dict(os.environ, {"MAVEN_BIN": "mvn-test"}), \
                patch("run_maven.subprocess.Popen", side_effect=fake_popen), \
                patch("run_maven.time.sleep"):
            result = run_maven(arguments, cwd=Path("."), attempts=3)
        return result, calls

    def test_transient_failure_retries_with_forced_update(self):
        result, calls = self.run_with_outputs([
            (["Could not transfer artifact: status code 429\n"], 1),
            (["BUILD SUCCESS\n"], 0),
        ], ["-B", "package"])

        self.assertEqual(0, result)
        self.assertEqual(["mvn-test", "-B", "package"], calls[0])
        self.assertEqual(["mvn-test", "-U", "-B", "package"], calls[1])

    def test_permanent_not_found_is_not_retried(self):
        result, calls = self.run_with_outputs([
            (["Could not transfer artifact: 404 Not Found\n"], 1),
        ], ["package"])

        self.assertEqual(1, result)
        self.assertEqual(1, len(calls))


if __name__ == "__main__":
    unittest.main()