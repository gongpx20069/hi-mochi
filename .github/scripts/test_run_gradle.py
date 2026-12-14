import contextlib
import io
import unittest
from unittest.mock import patch

import run_gradle


DOWNLOAD_ERROR = """> Could not resolve fixture:dependency:1.
> Could not GET 'https://repo.maven.apache.org/maven2/fixture/dependency.pom'.
> Received status code 429 from server: Too Many Requests
"""


class GradleRetryTest(unittest.TestCase):
    def verify(self, results):
        commands = []

        def execute(command):
            commands.append(list(command))
            return results[len(commands) - 1]

        with patch.object(run_gradle, "run", side_effect=execute), \
                patch.object(run_gradle.time, "sleep") as sleep, \
                contextlib.redirect_stdout(io.StringIO()):
            status = run_gradle.verify(["verifyNative", "verifyRelease", "--no-daemon"])
            return status, commands, sleep

    def test_transient_download_retries_same_gates_with_metadata_refresh(self):
        for code in ("429", "500", "502", "503", "504"):
            for method in ("GET", "HEAD"):
                with self.subTest(code=code, method=method):
                    error = DOWNLOAD_ERROR.replace("429", code).replace("GET", method)
                    status, commands, sleep = self.verify([(1, error), (0, "BUILD SUCCESSFUL")])
                    self.assertEqual(0, status)
                    self.assertEqual(
                        ["./gradlew", "verifyNative", "verifyRelease", "--no-daemon", "--console=plain"],
                        commands[0],
                    )
                    self.assertEqual(commands[0] + ["--refresh-dependencies"], commands[1])
                    sleep.assert_called_once_with(30)

    def test_persistent_download_failure_is_bounded_and_fails(self):
        status, commands, sleep = self.verify([(7, DOWNLOAD_ERROR)] * 3)
        self.assertEqual(7, status)
        self.assertEqual(3, len(commands))
        self.assertEqual([30, 60], [call.args[0] for call in sleep.call_args_list])
        self.assertEqual(commands[1], commands[2])

    def test_success_and_non_transient_failures_are_not_retried(self):
        for status, output in [(0, "BUILD SUCCESSFUL"), (1, "Compilation error"),
                               (1, DOWNLOAD_ERROR.replace("429", "404")),
                               (1, DOWNLOAD_ERROR + "There were failing tests"),
                               (1, DOWNLOAD_ERROR + "Lint found errors")]:
            with self.subTest(output=output):
                actual, commands, sleep = self.verify([(status, output)])
                self.assertEqual(status, actual)
                self.assertEqual(1, len(commands))
                sleep.assert_not_called()

    def test_process_output_and_exit_code_are_preserved(self):
        with contextlib.redirect_stdout(io.StringIO()) as output:
            status, log = run_gradle.run([
                run_gradle.sys.executable, "-c",
                "import sys; print('fixture stdout'); print('fixture stderr', file=sys.stderr); sys.exit(3)",
            ])
        self.assertEqual(3, status)
        self.assertIn("fixture stdout", log)
        self.assertIn("fixture stderr", log)
        self.assertEqual(log, output.getvalue())


if __name__ == "__main__":
    unittest.main()
