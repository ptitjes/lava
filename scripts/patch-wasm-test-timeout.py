#!/usr/bin/env python3
"""Generate a cached 1-class classpath override raising Amper's hardcoded 30s WasmJS test timeout.

Amper 0.15.0 defines `BrowserTestTaskKt.TEST_RUN_TIMEOUT = 30.seconds` with no config knob.
This patches that single `bipush 30` bytecode operand (without mutating the cached Kotlin CLI
distribution) and writes a thin launcher copy that prepends the override jar to `-cp`.
"""

import os
import re
import shlex
import sys
import tempfile
import zipfile

TARGET_CLASS = "org/jetbrains/amper/tasks/wasm/BrowserTestTaskKt.class"
TIMEOUT_PATTERN = re.compile(rb"\xb2..\x57\x10\x1e\xb2..\xb8..", re.DOTALL)
DIST_DIR_LINE = 'kotlin_cli_dist_dir=$(dirname "$(dirname "$script_path")")'
CLASSPATH_LINE = 'classpath="$kotlin_cli_dist_dir/lib/*"'


def patch_class_bytes(data: bytes, timeout_seconds: int) -> bytes:
    matches = list(TIMEOUT_PATTERN.finditer(data))
    if len(matches) != 1:
        raise ValueError(
            f"Expected exactly 1 bipush 30 timeout sequence in {TARGET_CLASS}, found {len(matches)}"
        )
    idx = matches[0].start() + 5  # offset of 0x1e operand in `bipush 30`
    assert data[idx - 1] == 0x10 and data[idx] == 0x1E
    return data[:idx] + bytes([timeout_seconds]) + data[idx + 1 :]


def atomic_write(path: str, content: bytes, mode: int = 0o644) -> None:
    directory = os.path.dirname(path)
    fd, tmp_path = tempfile.mkstemp(dir=directory, prefix=".tmp-")
    try:
        with os.fdopen(fd, "wb") as f:
            f.write(content)
        os.chmod(tmp_path, mode)
        os.replace(tmp_path, path)
    except Exception:
        if os.path.exists(tmp_path):
            os.unlink(tmp_path)
        raise


def main() -> int:
    if len(sys.argv) != 5:
        print(
            "Usage: patch-wasm-test-timeout.py <dist_dir> <patch_dir> <timeout_seconds> <flag_value>",
            file=sys.stderr,
        )
        return 1

    dist_dir, patch_dir, timeout_raw, flag_value = sys.argv[1:5]
    try:
        timeout_seconds = int(timeout_raw)
    except ValueError:
        print(f"WARNING: Invalid WASM_TEST_TIMEOUT_SECONDS={timeout_raw!r}; skipping patch", file=sys.stderr)
        return 1
    if not (1 <= timeout_seconds <= 127):
        print(
            f"WARNING: WASM_TEST_TIMEOUT_SECONDS={timeout_seconds} out of bipush range 1..127; skipping patch",
            file=sys.stderr,
        )
        return 1

    jar_path = os.path.join(dist_dir, "lib", "amper-cli-jvm.jar")
    launcher_src = os.path.join(dist_dir, "bin", "launcher.sh")
    if not os.path.isfile(jar_path) or not os.path.isfile(launcher_src):
        return 1

    with zipfile.ZipFile(jar_path, "r") as zf:
        if TARGET_CLASS not in zf.namelist():
            print(f"WARNING: {TARGET_CLASS} not found in {jar_path}; skipping patch", file=sys.stderr)
            return 1
        original_class = zf.read(TARGET_CLASS)

    try:
        patched_class = patch_class_bytes(original_class, timeout_seconds)
    except ValueError as e:
        print(f"WARNING: {e}; skipping patch", file=sys.stderr)
        return 1

    with open(launcher_src, "r", encoding="utf-8") as f:
        launcher_text = f.read()

    if launcher_text.count(DIST_DIR_LINE) != 1 or launcher_text.count(CLASSPATH_LINE) != 1:
        print(f"WARNING: Unexpected launcher.sh layout in {launcher_src}; skipping patch", file=sys.stderr)
        return 1

    os.makedirs(patch_dir, exist_ok=True)
    patch_jar = os.path.join(patch_dir, "browser-test-timeout.jar")
    patched_launcher = os.path.join(patch_dir, "launcher.sh")
    flag_path = os.path.join(patch_dir, ".flag")

    fd, tmp_jar = tempfile.mkstemp(dir=patch_dir, prefix=".tmp-", suffix=".jar")
    os.close(fd)
    try:
        with zipfile.ZipFile(tmp_jar, "w", compression=zipfile.ZIP_STORED) as out:
            out.writestr(TARGET_CLASS, patched_class)
        os.chmod(tmp_jar, 0o644)
        os.replace(tmp_jar, patch_jar)
    except Exception:
        if os.path.exists(tmp_jar):
            os.unlink(tmp_jar)
        raise

    patched_launcher_text = launcher_text.replace(
        DIST_DIR_LINE,
        f"kotlin_cli_dist_dir={shlex.quote(dist_dir)}",
        1,
    ).replace(
        CLASSPATH_LINE,
        f'classpath={shlex.quote(patch_jar)}:"$kotlin_cli_dist_dir/lib/*"',
        1,
    )
    atomic_write(patched_launcher, patched_launcher_text.encode("utf-8"), mode=0o755)
    atomic_write(flag_path, (flag_value + "\n").encode("utf-8"), mode=0o644)
    print(patched_launcher)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
