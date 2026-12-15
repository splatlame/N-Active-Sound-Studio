#!/usr/bin/env python3
"""Build scripts/ioniq5-probe/Ioniq5Probe.java -> dist/usb-probe/ ready for USB stick."""

from __future__ import annotations

import os
import shutil
import subprocess
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
PROBE_DIR = Path(__file__).resolve().parent
BUILD_DIR = REPO_ROOT / "build" / "ioniq5-probe"
USB_DIR = REPO_ROOT / "dist" / "usb-probe"


def find_sdk() -> Path:
    candidates = [
        os.environ.get("ANDROID_HOME"),
        os.environ.get("ANDROID_SDK_ROOT"),
        os.path.expandvars(r"%LOCALAPPDATA%\Android\Sdk"),
    ]
    for c in candidates:
        if c and Path(c).is_dir():
            return Path(c)
    raise SystemExit("Android SDK not found (set ANDROID_HOME)")


def find_android_jar(sdk: Path) -> Path:
    platforms = sorted((sdk / "platforms").glob("android-*/android.jar"))
    if not platforms:
        raise SystemExit(f"No android.jar found under {sdk / 'platforms'}")
    return platforms[0]


def find_d8(sdk: Path) -> Path:
    bt = sorted((sdk / "build-tools").glob("*/d8.bat"))
    if not bt:
        bt = sorted((sdk / "build-tools").glob("*/d8"))
    if not bt:
        raise SystemExit(f"No d8 found under {sdk / 'build-tools'}")
    return bt[-1]


def find_java_bin(tool: str) -> str:
    java_home = os.environ.get("JAVA_HOME")
    if java_home:
        cand = Path(java_home) / "bin" / (tool + (".exe" if os.name == "nt" else ""))
        if cand.is_file():
            return str(cand)
    found = shutil.which(tool)
    if found:
        return found
    raise SystemExit(f"{tool} not found")


def main() -> int:
    sdk = find_sdk()
    android_jar = find_android_jar(sdk)
    d8 = find_d8(sdk)
    javac = find_java_bin("javac")
    java = find_java_bin("java")

    if BUILD_DIR.exists():
        shutil.rmtree(BUILD_DIR)
    classes_dir = BUILD_DIR / "classes"
    classes_dir.mkdir(parents=True)

    # Compile to Java 7 bytecode (compatible with KitKat Dalvik / d8 --min-api 19)
    subprocess.run(
        [
            javac,
            "-source", "1.8",
            "-target", "1.8",
            "-Xlint:-options",
            "-cp", str(android_jar),
            "-d", str(classes_dir),
            str(PROBE_DIR / "Ioniq5Probe.java"),
        ],
        check=True,
    )

    # Host-JVM self-test of the 264-byte CAN-FD frame parser
    subprocess.run(
        [java, "-cp", f"{classes_dir}{os.pathsep}{android_jar}", "Ioniq5Probe", "--self-test"],
        check=True,
    )

    # Dex to API 19 (KitKat Dalvik) jar
    USB_DIR.mkdir(parents=True, exist_ok=True)
    probe_jar = USB_DIR / "probe.jar"
    class_files = sorted(str(p) for p in classes_dir.glob("*.class"))
    subprocess.run(
        [
            str(d8),
            "--min-api", "19",
            "--lib", str(android_jar),
            "--output", str(probe_jar),
            *class_files,
        ],
        check=True,
    )

    # Copy NEMESIS.data and NEMESIS.sh with guaranteed LF line endings
    for name in ("NEMESIS.data", "NEMESIS.sh"):
        data = (PROBE_DIR / name).read_bytes().replace(b"\r\n", b"\n")
        (USB_DIR / name).write_bytes(data)

    print(f"Built USB probe in {USB_DIR}")
    for p in sorted(USB_DIR.iterdir()):
        print(f"  {p.name} ({p.stat().st_size} bytes)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
