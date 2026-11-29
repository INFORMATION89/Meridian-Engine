#!/usr/bin/env python3
"""Run the packaged Meridian CLI against the recorded examples and compare its output.

Usage: python3 ci/cli_examples.py <path to the meridian executable>

The packaged CLI is started with no JAVA_HOME and an empty PATH, so it must use its own
runtime. Standard output is compared byte for byte with meridian-cli/src/test/resources/examples.
"""
import os
import subprocess
import sys
import tempfile

EXAMPLES = os.path.join("meridian-cli", "src", "test", "resources", "examples")


def main() -> int:
    exe = os.path.abspath(sys.argv[1])
    env = {k: v for k, v in os.environ.items() if not k.startswith("JAVA_HOME") and k.upper() != "PATH"}
    if os.name == "nt":
        env["PATH"] = os.path.join(os.environ.get("SystemRoot", r"C:\Windows"), "System32")
    else:
        env["PATH"] = tempfile.mkdtemp()
    failures = 0
    with open(os.path.join(EXAMPLES, "cases.txt"), encoding="utf-8") as f:
        cases = [line.rstrip("\n").split(";") for line in f if line.strip() and not line.startswith("#")]
    for name, code, *args in cases:
        run = subprocess.run([exe, *args], env=env, capture_output=True, timeout=120)
        with open(os.path.join(EXAMPLES, name), "rb") as expected_file:
            expected = expected_file.read()
        problems = []
        if run.returncode != int(code):
            problems.append(f"exit code {run.returncode}, expected {code}")
        if run.stdout != expected:
            problems.append("output differs from the recorded example")
        if problems:
            failures += 1
            print(f"FAIL {name}: {'; '.join(problems)}")
            print("--- actual stdout ---")
            print(run.stdout.decode("utf-8", "replace"))
            print("--- stderr ---")
            print(run.stderr.decode("utf-8", "replace"))
        else:
            print(f"ok   {name}")
    version = subprocess.run([exe, "--version"], env=env, capture_output=True, timeout=120)
    if version.returncode != 0 or not version.stdout.startswith(b"meridian "):
        failures += 1
        print("FAIL --version")
    print(f"{len(cases) + 1 - failures} passed, {failures} failed")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
