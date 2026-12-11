"""Run Maven with bounded retries for transient registry and network failures."""

from __future__ import annotations

import argparse
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import time


TRANSIENT = re.compile(
    r"(?:status code: (?:429|500|502|503|504)|too many requests|"
    r"could not transfer artifact|connection reset|connection timed out|"
    r"read timed out|temporary failure in name resolution|remote end hung up)",
    re.IGNORECASE,
)


def maven_executable() -> str:
    return os.getenv("MAVEN_BIN") or shutil.which("mvn") or "mvn"


def run_maven(arguments: list[str], *, env: dict[str, str] | None = None,
              cwd: Path | None = None, attempts: int = 3) -> int:
    if attempts < 1:
        raise ValueError("attempts must be positive")
    command = [maven_executable(), *arguments]
    for attempt in range(1, attempts + 1):
        result = subprocess.run(
            command, cwd=cwd, env=env, text=True, errors="replace",
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
        )
        if result.stdout:
            print(result.stdout, end="" if result.stdout.endswith("\n") else "\n", flush=True)
        if result.returncode == 0:
            return 0
        if attempt == attempts or not TRANSIENT.search(result.stdout or ""):
            return result.returncode
        delay = 2 ** attempt
        print(f"Maven transient failure; retrying in {delay} seconds ({attempt}/{attempts})", flush=True)
        time.sleep(delay)
    return 1


def main(argv: list[str] | None = None) -> int:
    arguments = list(sys.argv[1:] if argv is None else argv)
    if not arguments:
        print("Pass Maven arguments, for example: -B package -DskipTests", file=sys.stderr)
        return 2
    return run_maven(arguments, cwd=Path(__file__).resolve().parents[1])


if __name__ == "__main__":
    raise SystemExit(main())
