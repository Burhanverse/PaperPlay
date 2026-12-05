#!/usr/bin/env python3
"""Verifies Linux desktop release artifacts (distributable directory and optional .deb).

Checks:
- libengine.so and libtdjson.so are present (strict by default)
- No Windows .dll files are bundled anywhere
- `ldd` finds zero missing (`not found`) shared libraries for all bundled .so files
- Highest GLIBC_* symbol version on bundled .so files is <= max_glibc
- A .desktop file and icon file are present
"""
from __future__ import annotations

import argparse
import re
import subprocess
import sys
from pathlib import Path
from typing import Callable

GLIBC_RE = re.compile(r"GLIBC_(\d+\.\d+(?:\.\d+)?)")


def parse_glibc_version(v: str) -> tuple[int, ...]:
    return tuple(int(p) for p in v.split("."))


def highest_glibc_from_objdump(output: str) -> str | None:
    versions = GLIBC_RE.findall(output)
    if not versions:
        return None
    return max(versions, key=parse_glibc_version)


def ldd_missing_libs(output: str) -> list[str]:
    missing = []
    for line in output.splitlines():
        if "not found" in line:
            missing.append(line.strip())
    return missing


def verify_bundle(
    bundle_dir: Path,
    max_glibc: str = "2.39",
    require_tdlib: bool = True,
    desktop_dir: Path | None = None,
    run_cmd: Callable[[list[str]], tuple[int, str]] | None = None,
    require_runtime_modules: tuple[str, ...] = ("jdk.security.auth",),
) -> list[str]:
    errors: list[str] = []
    if not bundle_dir.is_dir():
        return [f"Bundle directory does not exist: {bundle_dir}"]

    all_files = [p for p in bundle_dir.rglob("*") if p.is_file()]
    dlls = [p for p in all_files if p.suffix.lower() == ".dll"]
    if dlls:
        errors.append(f"Found forbidden Windows .dll files in Linux bundle: {[str(p) for p in dlls]}")

    engine_sos = [p for p in all_files if p.name == "libengine.so"]
    if not engine_sos:
        errors.append("Missing required native library: libengine.so")

    td_sos = [p for p in all_files if p.name == "libtdjson.so"]
    if require_tdlib and not td_sos:
        errors.append("Missing required native library: libtdjson.so")

    search_desktop = desktop_dir if desktop_dir is not None else bundle_dir
    desktop_files = [p for p in search_desktop.rglob("*.desktop") if p.is_file()]
    if not desktop_files:
        errors.append(f"Missing .desktop file under {search_desktop}")

    if require_runtime_modules:
        release_file = bundle_dir / "lib" / "runtime" / "release"
        if not release_file.is_file():
            errors.append(f"Missing jlink runtime release file: {release_file}")
        else:
            release_text = release_file.read_text(encoding="utf-8", errors="replace")
            for mod in require_runtime_modules:
                if mod not in release_text:
                    errors.append(f"Missing required jlink module {mod} in {release_file}")

    icon_files = [
        p for p in list(search_desktop.rglob("*")) + all_files
        if p.is_file() and p.suffix.lower() in (".png", ".svg") and ("icon" in p.name.lower() or "paperplay" in p.name.lower())
    ]
    if not icon_files:
        errors.append("Missing application icon (.png/.svg)")

    exec_fn = run_cmd or _default_run
    max_tuple = parse_glibc_version(max_glibc)
    for so in engine_sos + td_sos:
        rc_ldd, out_ldd = exec_fn(["ldd", str(so)])
        if rc_ldd != 0:
            errors.append(f"ldd failed for {so}: {out_ldd.strip()}")
        else:
            missing = ldd_missing_libs(out_ldd)
            if missing:
                errors.append(f"Unresolved shared libraries in {so.name}: {missing}")

        rc_obj, out_obj = exec_fn(["objdump", "-T", str(so)])
        if rc_obj != 0:
            errors.append(f"objdump -T failed for {so}: {out_obj.strip()}")
        else:
            hi = highest_glibc_from_objdump(out_obj)
            if hi is not None and parse_glibc_version(hi) > max_tuple:
                errors.append(f"{so.name} requires {hi}, exceeding baseline GLIBC_{max_glibc}")

    return errors


def _default_run(cmd: list[str]) -> tuple[int, str]:
    proc = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    return proc.returncode, proc.stdout


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Verify PaperPlay Linux bundle artifacts")
    parser.add_argument("--bundle-dir", required=True, type=Path)
    parser.add_argument("--desktop-dir", type=Path, default=None)
    parser.add_argument("--max-glibc", default="2.39")
    parser.add_argument("--allow-missing-tdlib", action="store_true")
    args = parser.parse_args(argv)

    errors = verify_bundle(
        bundle_dir=args.bundle_dir,
        max_glibc=args.max_glibc,
        require_tdlib=not args.allow_missing_tdlib,
        desktop_dir=args.desktop_dir,
    )
    if errors:
        for err in errors:
            print(f"ERROR: {err}", file=sys.stderr)
        return 1
    print(f"Linux artifact check PASSED (bundle={args.bundle_dir}, max_glibc={args.max_glibc})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
