import os
from pathlib import Path
import subprocess
import tempfile
import unittest


class SmokeHeapTest(unittest.TestCase):
    def run_preparation(self, **overrides):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            calls = root / "calls"
            adb = root / "adb"
            adb.write_bytes("""#!/usr/bin/env bash
printf '%s\\n' "$*" >> "$ADB_CALLS"
case "$*" in
    'shell getprop ro.kernel.qemu') echo "$QEMU" ;;
    'shell id -u') echo "$ROOT_UID" ;;
    'shell getprop sys.boot_completed') echo 1 ;;
    'shell getprop dalvik.vm.heapsize'|'shell getprop dalvik.vm.heapgrowthlimit') echo "$HEAP" ;;
    'root'|'wait-for-device'|'shell stop'|'shell start') ;;
    'shell setprop sys.boot_completed 0') ;;
    'shell setprop dalvik.vm.heapsize 256m'|'shell setprop dalvik.vm.heapgrowthlimit 256m') exit "$WRITE_STATUS" ;;
    *) exit 99 ;;
esac
""".encode("utf-8"))
            adb.chmod(0o755)
            env = dict(os.environ, PATH=str(root) + os.pathsep + os.environ["PATH"],
                       ADB_CALLS=calls.as_posix(), QEMU="1", ROOT_UID="0",
                       HEAP="256m", WRITE_STATUS="0")
            env.update(overrides)
            result = subprocess.run(
                [os.environ.get("BASH", "bash"), str(Path(__file__).with_name("configure-smoke-heap.sh"))],
                env=env, text=True, capture_output=True, timeout=10,
            )
            return result, calls.read_text().splitlines()

    def test_sets_both_limits_before_restart_and_verifies_them(self):
        result, calls = self.run_preparation()
        self.assertEqual(0, result.returncode, result.stderr)
        stop, start = calls.index("shell stop"), calls.index("shell start")
        for name in ("heapsize", "heapgrowthlimit"):
            self.assertLess(stop, calls.index(f"shell setprop dalvik.vm.{name} 256m"))
            self.assertLess(calls.index(f"shell setprop dalvik.vm.{name} 256m"), start)
            self.assertLess(start, calls.index(f"shell getprop dalvik.vm.{name}"))

    def test_refuses_real_devices_and_unprivileged_emulators(self):
        for overrides in ({"QEMU": "0"}, {"ROOT_UID": "2000"}):
            with self.subTest(**overrides):
                result, calls = self.run_preparation(**overrides)
                self.assertNotEqual(0, result.returncode)
                self.assertNotIn("shell stop", calls)
                self.assertFalse(any("setprop" in call for call in calls))

    def test_property_failure_and_wrong_effective_limit_are_errors(self):
        for overrides in ({"WRITE_STATUS": "1"}, {"HEAP": "16m"}):
            with self.subTest(**overrides):
                result, _ = self.run_preparation(**overrides)
                self.assertNotEqual(0, result.returncode)


if __name__ == "__main__":
    unittest.main()
