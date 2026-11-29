#!/usr/bin/env python3
"""Restore each git-tracked file's mtime to its last-modifying commit timestamp.

Kotlin Toolchain's incremental cache keys task inputs by file size and mtime.
Normalizing tracked file timestamps after checkout keeps cached build outputs
valid across CI jobs and across commits for unmodified files.
"""

import os
import subprocess


def main() -> None:
    tracked = set(
        subprocess.check_output(["git", "ls-files", "-z"]).split(b"\0")[:-1]
    )
    remaining = set(tracked)

    log_output = subprocess.check_output(
        ["git", "log", "--no-renames", "--pretty=format:%x01%ct", "--name-only", "-z"]
    )
    for block in log_output.split(b"\x01")[1:]:
        newline = block.find(b"\n")
        if newline == -1:
            continue
        ts = int(block[:newline])
        for path in block[newline + 1 :].split(b"\0"):
            if path and path in remaining:
                remaining.remove(path)
                if os.path.lexists(path):
                    os.utime(path, (ts, ts), follow_symlinks=False)
        if not remaining:
            break

    if remaining:
        head_ts = int(
            subprocess.check_output(["git", "log", "-1", "--format=%ct"]).strip()
        )
        for path in remaining:
            if os.path.lexists(path):
                os.utime(path, (head_ts, head_ts), follow_symlinks=False)


if __name__ == "__main__":
    main()
