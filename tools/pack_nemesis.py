#!/usr/bin/env python3
"""Validate a NEMESIS package folder and build an installable .zip archive.

Usage:
    python tools/pack_nemesis.py <package_dir> -o <out.zip> [--usb-dir <dir>]
"""

from __future__ import annotations

import argparse
import configparser
import os
import re
import sys
import zipfile
from pathlib import Path

ID_RE = re.compile(r"^[A-Za-z0-9_][A-Za-z0-9._-]{0,63}$")
VER_RE = re.compile(r"^[0-9]+(\.[0-9]+)*$")


def find_manifest(pkg_dir: Path) -> Path:
    for entry in pkg_dir.iterdir():
        if entry.is_file() and entry.name.lower() == "nemesis.data":
            return entry
    raise SystemExit(f"error: NEMESIS.data not found at root of {pkg_dir}")


def strip_quotes(val: str) -> str:
    val = val.strip()
    if len(val) >= 2 and val[0] == val[-1] and val[0] in ('"', "'"):
        return val[1:-1]
    return val


def validate_manifest(manifest_path: Path, pkg_dir: Path) -> dict[str, str]:
    cp = configparser.ConfigParser(interpolation=None)
    cp.read(manifest_path, encoding="utf-8")
    if "nemesis" not in cp:
        raise SystemExit("error: NEMESIS.data missing [nemesis] section")

    meta = {k.lower(): strip_quotes(v) for k, v in cp["nemesis"].items()}
    errors: list[str] = []

    pkg_id = meta.get("id", "")
    if not pkg_id or not ID_RE.match(pkg_id) or ".." in pkg_id:
        errors.append(f"invalid id: {pkg_id!r} (max 64 chars, [A-Za-z0-9._-], no leading . or -, no ..)")

    desc_ver = meta.get("version", "1.0")
    if not VER_RE.match(desc_ver):
        errors.append(f"invalid descriptor version: {desc_ver!r}")

    pkg_ver = meta.get("package-version", "")
    if pkg_ver and not VER_RE.match(pkg_ver):
        errors.append(f"invalid package-version: {pkg_ver!r} (dotted numbers only)")

    for key, limit in (("short-desc", 64), ("detailed-desc", 256), ("changelog", 64), ("os", 1024), ("models", 1024)):
        if len(meta.get(key, "")) > limit:
            errors.append(f"{key} exceeds {limit} chars ({len(meta[key])})")

    # Check relative paths referenced in [nemesis] and [app.N]/[service.N]/[file.N]
    path_keys = ("preinstall", "postinstall", "preuninstall", "postuninstall", "favicon")
    for k in path_keys:
        p = meta.get(k, "")
        if p:
            if ".." in p.split("/"):
                errors.append(f"{k} contains '..': {p}")
            elif not p.startswith("/") and not (pkg_dir / p).exists():
                errors.append(f"{k} points to missing file: {p}")

    for sec in cp.sections():
        if sec.startswith(("app.", "service.", "file.", "patch.")):
            for key in ("path", "source", "tool", "pack"):
                if key in cp[sec]:
                    val = strip_quotes(cp[sec][key])
                    if ".." in val.replace("\\", "/").split("/"):
                        errors.append(f"[{sec}] {key} contains '..': {val}")
                    elif not val.startswith("/") and not (pkg_dir / val).exists():
                        errors.append(f"[{sec}] {key} points to missing path: {val}")

    if errors:
        raise SystemExit("NEMESIS.data validation failed:\n  - " + "\n  - ".join(errors))

    return meta


def build_zip(pkg_dir: Path, out_zip: Path) -> int:
    out_zip.parent.mkdir(parents=True, exist_ok=True)
    count = 0
    with zipfile.ZipFile(out_zip, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        for root, dirs, files in os.walk(pkg_dir):
            dirs.sort()
            files.sort()
            for fname in files:
                full = Path(root) / fname
                rel = full.relative_to(pkg_dir).as_posix()
                info = zipfile.ZipInfo(rel)
                info.compress_type = zipfile.ZIP_DEFLATED
                # Preserve executable bit for shell scripts
                if rel.endswith(".sh") or rel.startswith(("bin/", "svc/", "scripts/")):
                    info.external_attr = (0o100755 << 16)
                else:
                    info.external_attr = (0o100644 << 16)
                data = full.read_bytes()
                # Normalize CRLF -> LF for shell scripts and NEMESIS.data
                if rel.endswith(".sh") or rel.lower() == "nemesis.data":
                    data = data.replace(b"\r\n", b"\n")
                zf.writestr(info, data)
                count += 1
    return count


def write_usb_layout(out_zip: Path, usb_dir: Path) -> None:
    pkg_dest = usb_dir / "packages" / out_zip.name
    pkg_dest.parent.mkdir(parents=True, exist_ok=True)
    pkg_dest.write_bytes(out_zip.read_bytes())
    usb_manifest = (
        "[nemesis]\n"
        "version=1.0\n"
        "type=install\n"
        f"path=packages/{out_zip.name}\n"
    )
    (usb_dir / "NEMESIS.data").write_bytes(usb_manifest.encode("utf-8"))


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Build a NEMESIS package zip.")
    parser.add_argument("package_dir", type=Path, help="Folder containing NEMESIS.data")
    parser.add_argument("-o", "--output", type=Path, required=True, help="Output .zip path")
    parser.add_argument("--usb-dir", type=Path, help="Optional folder to populate as a USB install root")
    args = parser.parse_args(argv)

    pkg_dir = args.package_dir.resolve()
    if not pkg_dir.is_dir():
        raise SystemExit(f"error: not a directory: {pkg_dir}")

    manifest = find_manifest(pkg_dir)
    meta = validate_manifest(manifest, pkg_dir)
    count = build_zip(pkg_dir, args.output)
    print(f"Packed {meta['id']} ({meta.get('package-version', 'unversioned')}) -> {args.output} ({count} files)")

    if args.usb_dir:
        write_usb_layout(args.output, args.usb_dir)
        print(f"USB install root written to {args.usb_dir}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
