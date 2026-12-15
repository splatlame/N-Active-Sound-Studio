#!/usr/bin/env python3
"""Build & v1-sign the 2023 Ioniq 5 English 600-car APK from source + v0.11.0-en release assets."""

from __future__ import annotations

import argparse
import os
import shutil
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

APP_ROOT = Path(__file__).resolve().parent
REPO_ROOT = APP_ROOT


def find_sdk() -> Path:
    for c in (os.getenv("ANDROID_HOME"), os.getenv("ANDROID_SDK_ROOT"), os.path.expandvars(r"%LOCALAPPDATA%\Android\Sdk")):
        if c and Path(c).is_dir():
            return Path(c)
    raise SystemExit("Android SDK not found")


def find_build_tools(sdk: Path) -> Path:
    cands = sorted((sdk / "build-tools").glob("*"))
    if not cands:
        raise SystemExit("No build-tools found")
    return cands[-1]


def find_jdk_tool(name: str) -> str:
    jh = os.getenv("JAVA_HOME")
    if jh:
        p = Path(jh) / "bin" / (name + (".exe" if os.name == "nt" else ""))
        if p.is_file():
            return str(p)
    found = shutil.which(name)
    if not found:
        raise SystemExit(f"{name} not found")
    return found


def ensure_keystore(ks: Path) -> None:
    if ks.is_file():
        return
    ks.parent.mkdir(parents=True, exist_ok=True)
    keytool = find_jdk_tool("keytool")
    subprocess.run(
        [
            keytool, "-genkeypair", "-v",
            "-keystore", str(ks),
            "-storepass", "ioniq5asd",
            "-keypass", "ioniq5asd",
            "-alias", "ioniq5asd",
            "-keyalg", "RSA",
            "-keysize", "2048",
            "-validity", "10000",
            "-dname", "CN=Ioniq5 Active Sound,O=Custom,C=US",
        ],
        check=True,
    )


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--release-zip", type=Path, help="Path to N-Active-Sound-Studio-0.11.0-Grandeur-Full-EN.zip")
    parser.add_argument(
        "--base-apk",
        type=Path,
        default=REPO_ROOT / "packages" / "ioniq5-active-sound" / "app" / "N-Active-Sound-Studio-Ioniq5-EN.apk",
        help="Existing EN APK to reuse assets/native libs/manifest from when --release-zip is not provided",
    )
    parser.add_argument("--sim", action="store_true", help="Build emulator/PC simulator APK (SimBuild.ENABLED=true; never use in car)")
    parser.add_argument("--output", type=Path, default=None)
    args = parser.parse_args()
    if args.output is None:
        args.output = REPO_ROOT / "dist" / (
            "N-Active-Sound-Studio-Ioniq5-SIM-signed.apk" if args.sim else "N-Active-Sound-Studio-Ioniq5-EN-signed.apk"
        )

    sdk = find_sdk()
    platform_jar = sdk / "platforms" / "android-19" / "android.jar"
    if not platform_jar.is_file():
        raise SystemExit(f"Missing {platform_jar}")
    bt = find_build_tools(sdk)
    javac = find_jdk_tool("javac")
    java = find_jdk_tool("java")
    zipalign = bt / ("zipalign.exe" if os.name == "nt" else "zipalign")
    apksigner = bt / ("apksigner.bat" if os.name == "nt" else "apksigner")
    d8_jar = bt / "lib" / "d8.jar"

    ks = REPO_ROOT / "build" / "ioniq5-asd.jks"
    ensure_keystore(ks)

    args.output.parent.mkdir(parents=True, exist_ok=True)

    with tempfile.TemporaryDirectory(prefix="ioniq5-apk-") as td:
        work = Path(td)
        classes_dir = work / "classes"
        classes_dir.mkdir()

        # 1. Compile all Java sources against API 19 (with English UI enabled)
        sources = sorted((APP_ROOT / "app" / "src").rglob("*.java"))
        default_language = APP_ROOT / "app" / "src" / "com" / "grandeur5w" / "activesound" / "StudioLanguage.java"
        language_class = work / "StudioLanguage.java"
        language_class.write_text(
            "package com.grandeur5w.activesound;\n"
            "final class StudioLanguage {\n"
            "    static final boolean ENGLISH = true;\n"
            "    private StudioLanguage() { }\n"
            "}\n",
            encoding="utf-8",
        )
        sources[sources.index(default_language)] = language_class
        if args.sim:
            default_sim = APP_ROOT / "app" / "src" / "com" / "grandeur5w" / "activesound" / "SimBuild.java"
            sim_class = work / "SimBuild.java"
            sim_class.write_text(
                "package com.grandeur5w.activesound;\n"
                "final class SimBuild {\n"
                "    static final boolean ENABLED = true;\n"
                "    private SimBuild() { }\n"
                "}\n",
                encoding="utf-8",
            )
            sources[sources.index(default_sim)] = sim_class
        src_list = work / "sources.txt"
        src_list.write_text("".join(f'"{p.as_posix()}"\n' for p in sources), encoding="utf-8")
        subprocess.run(
            [
                javac, "-encoding", "UTF-8", "-g:none",
                "-source", "8", "-target", "8", "-Xlint:-options",
                "-bootclasspath", str(platform_jar),
                "-d", str(classes_dir),
                "@" + str(src_list),
            ],
            check=True,
        )

        # 2. Jar + dex to API 19 (KitKat Dalvik DEX 035)
        compiled_jar = work / "compiled.jar"
        with zipfile.ZipFile(compiled_jar, "w") as jf:
            for cls in sorted(classes_dir.rglob("*.class")):
                jf.write(cls, cls.relative_to(classes_dir).as_posix())

        subprocess.run(
            [
                java, "-cp", str(d8_jar), "com.android.tools.r8.D8",
                "--release", "--min-api", "19",
                "--lib", str(platform_jar),
                "--output", str(work),
                str(compiled_jar),
            ],
            check=True,
        )
        new_dex = (work / "classes.dex").read_bytes()
        if not new_dex.startswith(b"dex\n035\x00"):
            raise SystemExit(f"Unexpected DEX magic: {new_dex[:8]!r}")

        # 3. Repackage official v0.11.0-en APK with our new classes.dex (preserving 600-car EN assets & native libs)
        base_apk = work / "base.apk"
        if args.release_zip is not None:
            with zipfile.ZipFile(args.release_zip, "r") as rz:
                base_apk.write_bytes(rz.read("N-Active-Sound-Studio-0.11.0-Grandeur.apk"))
        elif args.base_apk.is_file():
            shutil.copy2(args.base_apk, base_apk)
        else:
            raise SystemExit(f"Provide --release-zip or an existing --base-apk (missing {args.base_apk})")

        unsigned_apk = work / "unsigned.apk"
        with zipfile.ZipFile(base_apk, "r") as src_apk, zipfile.ZipFile(unsigned_apk, "w", compression=zipfile.ZIP_DEFLATED) as dst_apk:
            for item in src_apk.infolist():
                if item.filename.startswith("META-INF/") or item.filename == "classes.dex":
                    continue
                if args.sim and item.filename.startswith("lib/"):
                    continue
                raw = src_apk.read(item.filename)
                zi = zipfile.ZipInfo(item.filename, date_time=(1980, 1, 1, 0, 0, 0))
                zi.compress_type = item.compress_type
                zi.external_attr = item.external_attr
                dst_apk.writestr(zi, raw)
            dex_info = zipfile.ZipInfo("classes.dex", date_time=(1980, 1, 1, 0, 0, 0))
            dex_info.compress_type = zipfile.ZIP_DEFLATED
            dex_info.external_attr = (0o100644 << 16)
            dst_apk.writestr(dex_info, new_dex)

        # 4. Zipalign + v1 JAR sign for Android 4.4.2 KitKat
        aligned_apk = work / "aligned.apk"
        subprocess.run([str(zipalign), "-f", "-p", "4", str(unsigned_apk), str(aligned_apk)], check=True)
        subprocess.run(
            [
                str(apksigner), "sign",
                "--ks", str(ks),
                "--ks-pass", "pass:ioniq5asd",
                "--key-pass", "pass:ioniq5asd",
                "--ks-key-alias", "ioniq5asd",
                "--min-sdk-version", "19",
                "--v1-signing-enabled", "true",
                "--v2-signing-enabled", "true" if args.sim else "false",
                "--v3-signing-enabled", "false",
                "--v4-signing-enabled", "false",
                "--out", str(args.output),
                str(aligned_apk),
            ],
            check=True,
        )

        # 5. Verify v1 signature
        subprocess.run([str(apksigner), "verify", "--min-sdk-version", "19", "--verbose", str(args.output)], check=True)

    print(f"SIGNED_APK_OK: {args.output} ({args.output.stat().st_size} bytes)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
