import re
import subprocess
import sys
import time


def run(command):
    lines = []
    with subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                          text=True, encoding="utf-8", errors="replace") as process:
        for line in process.stdout:
            print(line, end="", flush=True)
            lines.append(line)
        return process.wait(), "".join(lines)


def verify(arguments):
    command = ["./gradlew", *arguments, "--console=plain"]
    for attempt in range(3):
        status, output = run(command)
        transient = "Could not resolve" in output and re.search(
            r"> Could not (?:GET|HEAD) 'https://[^']+'\.\s+"
            r"> Received status code (?:429|500|502|503|504) from server",
            output,
        )
        failed_checks = re.search(
            r"There were failing tests|Compilation error|Compilation failed|Lint found|There were lint errors",
            output,
        )
        if status == 0 or attempt == 2 or not transient or failed_checks:
            return status
        delay = 30 * (attempt + 1)
        print(f"::warning::Dependency server temporarily unavailable; retrying Gradle "
              f"in {delay}s (attempt {attempt + 2}/3).", flush=True)
        time.sleep(delay)
        if "--refresh-dependencies" not in command:
            command.append("--refresh-dependencies")


if __name__ == "__main__":
    sys.exit(verify(sys.argv[1:]))
