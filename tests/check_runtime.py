#!/usr/bin/env python3
"""Run production vehicle, preference and REV checks on the host JDK."""
import argparse
import os
from pathlib import Path
import subprocess
import tempfile


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--android-jar", type=Path,
                        help="Android API 19 android.jar (default uses ANDROID_HOME)")
    args = parser.parse_args()
    jar = args.android_jar
    if jar is None:
        sdk = os.environ.get("ANDROID_HOME")
        if sdk:
            jar = Path(sdk) / "platforms" / "android-19" / "android.jar"
    if jar is None or not jar.is_file():
        parser.error("Set ANDROID_HOME or supply --android-jar with the Android API 19 android.jar")
    tests = Path(__file__).resolve().parent
    source = tests.parent / "app" / "src"
    with tempfile.TemporaryDirectory() as directory:
        subprocess.run(["javac", "-encoding", "UTF-8", "-source", "8", "-target", "8",
                        "-bootclasspath", str(jar), "-sourcepath", str(source), "-d", directory,
                        str(tests / "RuntimeChecks.java"), str(tests / "VehicleProfileChecks.java"),
                        str(tests / "Ioniq5ProfileChecks.java")], check=True)
        subprocess.run(["java", "-cp", os.pathsep.join((directory, str(jar))),
                        "com.grandeur5w.activesound.RuntimeChecks"], check=True)
        subprocess.run(["java", "-cp", os.pathsep.join((directory, str(jar))),
                        "com.grandeur5w.activesound.Ioniq5ProfileChecks"], check=True)


if __name__ == "__main__":
    main()
