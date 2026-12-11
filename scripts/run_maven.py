"""Run Maven with bounded retries for transient registry and network failures."""

from __future__ import annotations

import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import time


TRANSIENT = re.compile(
    r"(?:status code:?\s*(?:429|500|502|503|504)|too many requests|"
    r"connection reset|connection timed out|network is unreachable|unknown host|"
    r"read timed out|temporary failure in name resolution|remote end hung up)",
    re.IGNORECASE,
)


def maven_executable() -> str:
    return os.getenv("MAVEN_BIN") or shutil.which("mvn") or "mvn"


def run_maven(arguments: list[str], *, env: dict[str, str] | None = None,
              cwd: Path | None = None, attempts: int = 3) -> int:
    if attempts < 1:
        raise ValueError("attempts must be positive")
    executable = maven_executable()
    for attempt in range(1, attempts + 1):
        command = [executable, *arguments]
        if attempt > 1 and "-U" not in arguments and "--update-snapshots" not in arguments:
            command.insert(1, "-U")
        transient = False
        process = subprocess.Popen(
            command, cwd=cwd, env=env, text=True, errors="replace", bufsize=1,
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
        )
        for line in process.stdout:
            print(line, end="", flush=True)
            transient = transient or bool(TRANSIENT.search(line))
        returncode = process.wait()
        if returncode == 0:
            return 0
        if attempt == attempts or not transient:
            return returncode
        delay = 2 ** attempt
        print(f"Maven transient failure; retrying in {delay} seconds ({attempt}/{attempts})", flush=True)
        time.sleep(delay)


def main(argv: list[str] | None = None) -> int:
    arguments = list(sys.argv[1:] if argv is None else argv)
    if not arguments:
        print("Pass Maven arguments, for example: -B package -DskipTests", file=sys.stderr)
        return 2
    return run_maven(arguments, cwd=Path(__file__).resolve().parents[1])


if __name__ == "__main__":
    raise SystemExit(main())
