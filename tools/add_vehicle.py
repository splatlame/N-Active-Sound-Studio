#!/usr/bin/env python3
"""Add support for additional Hyundai/Kia/Genesis Gen5W (S5W_M) vehicles to Active Sound Studio.

Subcommands:
    probe     Build the read-only USB diagnostic probe (and optionally copy to a USB drive)
    analyze   Inspect a collected probe folder for identity, framework hashes, audio, and CAN compatibility
    generate  Register a vehicle profile from a probe folder, regenerate CustomVehicleProfiles.java, and optionally build/pack
    list      List built-in and custom registered vehicle profiles
    remove    Remove a custom vehicle profile by id
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parent.parent
APP_ROOT = REPO_ROOT
SRC_DIR = APP_ROOT / "app" / "src" / "com" / "grandeur5w" / "activesound"
CUSTOM_JAVA = SRC_DIR / "CustomVehicleProfiles.java"
CUSTOM_REGISTRY = REPO_ROOT / "tools" / "custom_vehicles.json"
PROBE_BUILDER = REPO_ROOT / "scripts" / "ioniq5-probe" / "build_probe.py"
DIST_PROBE = REPO_ROOT / "dist" / "usb-probe"
PKG_DIR = REPO_ROOT / "packages" / "ioniq5-active-sound"

IDENTITY_KEYS = (
    "ro.build.fingerprint",
    "ro.product.name",
    "ro.build.version.incremental",
    "ro.build.version.release",
    "ro.hardware",
    "ro.build.product",
    "sys.product.partnumber",
)

COMMON_FRAMEWORK_FILES = (
    "/system/framework/automotive.odex",
    "/system/framework/com.hkmc.ext.hcan.odex",
    "/system/framework/com.infobank.odex",
    "/system/framework/framework2.odex",
    "/system/bin/hscand",
)

AUTO_SVC_JAR = "/system/framework/automotive-service.jar"
AUTO_SVC_ODEX = "/system/framework/automotive-service.odex"
REQUIRED_FRAMEWORK_FILES = COMMON_FRAMEWORK_FILES + (AUTO_SVC_JAR, AUTO_SVC_ODEX)

# Built-in profiles (for duplicate detection and `list`)
BUILTIN_PROFILES = (
    {
        "id": "igpe21-kor-v039-260902",
        "label": "Grandeur IGPE 3.0 LPI",
        "powertrain": "ICE",
        "adapter": "grandeur-classic",
        "ro.build.product": "IGPE21.KOR.0000.V039.001.260902",
    },
    {
        "id": "neev23-usa-v015-260507",
        "label": "Hyundai Ioniq 5 SEL (NE EV)",
        "powertrain": "EV",
        "adapter": "ioniq5-canfd",
        "ro.build.product": "NEEV23.USA.0000.V015.012.260507",
    },
)

ID_RE = re.compile(r"^[a-z0-9][a-z0-9._-]{1,63}$")
HEX64_RE = re.compile(r"^[0-9a-f]{64}$")
GETPROP_RE = re.compile(r"^\[([^\]]+)\]:\s*\[(.*)\]$")
FW_HASH_RE = re.compile(r"^(\S+)\s*\|\s*bytes=(\d+)\s*\|\s*sha256=([0-9a-fA-F]{64})$")
FN_LINE_RE = re.compile(
    r"^fn=0x([0-9a-fA-F]+)\s+count=(\d+)\s+len=(\d+)\s+changed=(true|false)\s+"
    r"first=([0-9a-fA-F]*)\s+last=([0-9a-fA-F]*)\s+diff=([0-9a-fA-F]*)$"
)


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        while True:
            chunk = f.read(65536)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


def resolve_probe_dir(raw: Path) -> Path:
    p = raw.resolve()
    if (p / "probe_report.txt").is_file() or (p / "getprop.txt").is_file():
        return p
    nested = p / "ioniq5-probe"
    if (nested / "probe_report.txt").is_file() or (nested / "getprop.txt").is_file():
        return nested
    raise SystemExit(
        f"error: could not find probe_report.txt or getprop.txt in {p} (or {nested})"
    )


def parse_getprop(path: Path) -> dict[str, str]:
    props: dict[str, str] = {}
    if not path.is_file():
        return props
    for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
        m = GETPROP_RE.match(line.strip())
        if m:
            props[m.group(1)] = m.group(2)
    return props


def parse_probe_report(path: Path) -> dict[str, Any]:
    out: dict[str, Any] = {
        "sdk": None,
        "abi": "",
        "properties": {},
        "framework": {},
        "features": {},
        "audio_streams": [],
        "audio_error": "",
    }
    if not path.is_file():
        return out
    section = ""
    for raw_line in path.read_text(encoding="utf-8", errors="replace").splitlines():
        line = raw_line.strip()
        if not line:
            continue
        if line.startswith("--- ") and line.endswith(" ---"):
            section = line[4:-4].strip()
            continue
        if line.startswith("sdk="):
            for tok in line.split():
                if tok.startswith("sdk="):
                    try:
                        out["sdk"] = int(tok.split("=", 1)[1])
                    except ValueError:
                        pass
                elif tok.startswith("abi="):
                    out["abi"] = tok.split("=", 1)[1]
            continue
        if section == "PROPERTIES" and "=" in line:
            k, v = line.split("=", 1)
            if not v.startswith("<ERR:"):
                out["properties"][k.strip()] = v.strip()
        elif section == "FRAMEWORK HASHES":
            m = FW_HASH_RE.match(line)
            if m:
                out["framework"][m.group(1)] = {
                    "bytes": int(m.group(2)),
                    "sha256": m.group(3).lower(),
                }
        elif section == "OEM FEATURES" and "=" in line:
            k, v = line.split("=", 1)
            out["features"][k.strip()] = v.strip()
        elif section.startswith("MICOM AUDIO MANAGER"):
            if line.startswith("streamParam(") and "=null" not in line and "<ERR:" not in line:
                out["audio_streams"].append(line)
            elif "error:" in line.lower():
                out["audio_error"] = line
    return out


def parse_hscan_summary(path: Path) -> dict[str, Any]:
    out: dict[str, Any] = {
        "present": path.is_file(),
        "status": "missing",
        "canfd": {"completeBatches": 0, "uniqueFns": 0, "fns": {}},
        "classic": {"completeBatches": 0, "uniqueFns": 0, "fns": {}},
    }
    if not path.is_file():
        return out
    bucket: str | None = None
    for raw_line in path.read_text(encoding="utf-8", errors="replace").splitlines():
        line = raw_line.strip()
        if not line:
            continue
        if line.startswith("status="):
            out["status"] = line.split()[0].split("=", 1)[1]
        elif "CAN-FD" in line and line.startswith("---"):
            bucket = "canfd"
        elif "CLASSIC CAN" in line and line.startswith("---"):
            bucket = "classic"
        elif bucket and line.startswith("validFrames="):
            for tok in line.split():
                if tok.startswith("completeBatches="):
                    out[bucket]["completeBatches"] = int(tok.split("=", 1)[1])
                elif tok.startswith("uniqueFns="):
                    out[bucket]["uniqueFns"] = int(tok.split("=", 1)[1])
        elif bucket:
            m = FN_LINE_RE.match(line)
            if m:
                fn_id = int(m.group(1), 16)
                out[bucket]["fns"][fn_id] = {
                    "hex": f"0x{fn_id:04x}",
                    "count": int(m.group(2)),
                    "len": int(m.group(3)),
                    "changed": m.group(4) == "true",
                    "first": m.group(5),
                    "last": m.group(6),
                    "diff": m.group(7),
                }
    return out


def analyze_probe(probe_dir: Path) -> dict[str, Any]:
    pdir = resolve_probe_dir(probe_dir)
    report = parse_probe_report(pdir / "probe_report.txt")
    getprop = parse_getprop(pdir / "getprop.txt")

    # Merge properties: probe_report.txt takes precedence, fallback to getprop.txt
    props: dict[str, str] = {}
    for key in IDENTITY_KEYS:
        val = report["properties"].get(key) or getprop.get(key) or ""
        if val:
            props[key] = val

    sdk = report["sdk"]
    if sdk is None and getprop.get("ro.build.version.sdk"):
        try:
            sdk = int(getprop["ro.build.version.sdk"])
        except ValueError:
            sdk = None
    abi = report["abi"] or getprop.get("ro.product.cpu.abi", "")

    # Merge framework hashes: probe_report.txt first, fallback to hashing copied files in framework/
    fw: dict[str, dict[str, Any]] = dict(report["framework"])
    fw_dir = pdir / "framework"
    if fw_dir.is_dir():
        for full_path in REQUIRED_FRAMEWORK_FILES:
            if full_path not in fw:
                local_copy = fw_dir / Path(full_path).name
                if local_copy.is_file() and local_copy.stat().st_size > 0:
                    fw[full_path] = {
                        "bytes": local_copy.stat().st_size,
                        "sha256": sha256_file(local_copy),
                    }

    hscan = parse_hscan_summary(pdir / "hscan_summary.txt")

    errors: list[str] = []
    warnings: list[str] = []

    if sdk != 19:
        errors.append(f"Unsupported Android SDK: {sdk!r} (Gen5W Active Sound requires API 19 / Android 4.4.2)")
    if abi and not abi.startswith("armeabi"):
        errors.append(f"Unsupported CPU ABI: {abi!r} (expected armeabi-v7a)")

    name = props.get("ro.product.name", "")
    hw = props.get("ro.hardware", "")
    family_ok = (
        sdk == 19
        and (not abi or abi.startswith("armeabi"))
        and name.startswith("wp_daudioplus_")
        and (hw.startswith("tcc897") or hw.startswith("tcc803"))
    )
    if not family_ok:
        warnings.append(
            f"Head unit does not match known Gen5W family (ro.product.name={name!r}, ro.hardware={hw!r})"
        )

    missing_props = [k for k in IDENTITY_KEYS if not props.get(k)]
    if missing_props:
        errors.append("Missing required identity properties: " + ", ".join(missing_props))

    missing_fw = [f for f in REQUIRED_FRAMEWORK_FILES if f not in fw]
    if missing_fw:
        errors.append("Missing required framework hashes/files: " + ", ".join(missing_fw))

    # Determine powertrain & CAN adapter compatibility
    features = report["features"]
    is_ev_feat = (
        features.get("Feature.com.hkmc.hardware.ev") == "true"
        or features.get("Feature.com.hkmc.hardware.ev2") == "true"
    )
    is_hev_feat = (
        features.get("Feature.com.hkmc.hardware.hev") == "true"
        or features.get("Feature.com.hkmc.hardware.phev") == "true"
    )

    fd_fns = hscan["canfd"]["fns"]
    std_fns = hscan["classic"]["fns"]
    has_fd_vcu = 0x00E1 in fd_fns
    has_fd_speed = (0x00E9 in fd_fns) or (0x0060 in fd_fns)
    has_fd_brake = 0x0101 in fd_fns

    can_verdict = "NO_HSCAN_CAPTURE"
    recommended_adapter = ""
    recommended_powertrain = "EV" if is_ev_feat else ("HEV" if is_hev_feat else "ICE")
    recommended_gears = 8 if recommended_powertrain == "EV" else 6

    if hscan["present"]:
        if hscan["canfd"]["completeBatches"] > 0 and has_fd_vcu and has_fd_speed:
            can_verdict = "COMPATIBLE_EGMP_EV"
            recommended_adapter = "ioniq5-canfd"
            recommended_powertrain = "EV"
            recommended_gears = 8
            if not has_fd_brake:
                warnings.append("CAN-FD 0x0101 (IEB brake pressure) not seen; pedal/speed/gear still work.")
        elif hscan["classic"]["completeBatches"] > 0 and hscan["canfd"]["completeBatches"] == 0:
            can_verdict = "COMPATIBLE_CLASSIC_ICE"
            recommended_adapter = "grandeur-classic"
            recommended_powertrain = "ICE"
            recommended_gears = 6
            warnings.append(
                "Classic CAN stream detected (GrandeurV039Input.FACTORY). Verify RPM/pedal/gear scaling in-car."
            )
        elif hscan["canfd"]["completeBatches"] > 0 or hscan["classic"]["completeBatches"] > 0:
            can_verdict = "NEEDS_CAN_MAPPING"
            warnings.append(
                "HSCAN frames captured, but standard E-GMP EV IDs (0x00e1 + 0x00e9/0x0060) were not found."
            )
        else:
            can_verdict = "EMPTY_HSCAN_CAPTURE"
            warnings.append(
                "No decoded HSCAN frames in capture. Ensure car is in READY/ON mode (not just ACC) during the 30s probe."
            )
    else:
        warnings.append("hscan_summary.txt missing; cannot verify CAN signal compatibility.")

    if not report["audio_streams"]:
        warnings.append("MicomAudioManager stream parameters not confirmed in probe_report.txt.")

    changing_fd = [v["hex"] for v in fd_fns.values() if v["changed"]][:16]
    changing_std = [v["hex"] for v in std_fns.values() if v["changed"]][:16]

    # Suggest a clean slug from ro.build.product
    prod = props.get("ro.build.product", "")
    slug_base = re.sub(r"[^a-z0-9]+", "-", prod.lower()).strip("-")
    if not slug_base:
        slug_base = re.sub(r"[^a-z0-9]+", "-", name.lower()).strip("-") or "custom-gen5w"
    suggested_id = slug_base[:64]

    # Check if already registered
    already_registered = None
    for b in BUILTIN_PROFILES:
        if prod and b["ro.build.product"] == prod:
            already_registered = f"built-in ({b['id']})"
    for c in load_custom_registry():
        if c.get("properties", {}).get("ro.build.product") == prod and prod:
            already_registered = f"custom ({c['id']})"

    return {
        "probeDir": str(pdir),
        "sdk": sdk,
        "abi": abi,
        "familyOk": family_ok,
        "properties": props,
        "framework": fw,
        "features": features,
        "audioStreamsFound": len(report["audio_streams"]),
        "canVerdict": can_verdict,
        "canfdBatches": hscan["canfd"]["completeBatches"],
        "classicBatches": hscan["classic"]["completeBatches"],
        "egmpSignals": {
            "0x00e1_vcu_drive": has_fd_vcu,
            "0x00e9_wheel_speed": 0x00E9 in fd_fns,
            "0x0060_cluster_speed": 0x0060 in fd_fns,
            "0x0101_ieb_brake": has_fd_brake,
        },
        "changingCanFdFns": changing_fd,
        "changingClassicFns": changing_std,
        "recommendedAdapter": recommended_adapter,
        "recommendedPowertrain": recommended_powertrain,
        "recommendedGears": recommended_gears,
        "suggestedId": suggested_id,
        "alreadyRegistered": already_registered,
        "errors": errors,
        "warnings": warnings,
    }


def load_custom_registry(registry_path: Path = CUSTOM_REGISTRY) -> list[dict[str, Any]]:
    if not registry_path.is_file():
        return []
    data = json.loads(registry_path.read_text(encoding="utf-8"))
    if not isinstance(data, list):
        raise SystemExit(f"error: {registry_path} must be a JSON array")
    return data


def save_custom_registry(entries: list[dict[str, Any]], registry_path: Path = CUSTOM_REGISTRY) -> None:
    registry_path.parent.mkdir(parents=True, exist_ok=True)
    registry_path.write_text(json.dumps(entries, indent=2, sort_keys=False) + "\n", encoding="utf-8")


def java_str(value: str) -> str:
    escaped = (
        value.replace("\\", "\\\\")
        .replace('"', '\\"')
        .replace("\n", "\\n")
        .replace("\r", "\\r")
    )
    return f'"{escaped}"'


def render_custom_profiles_java(entries: list[dict[str, Any]]) -> str:
    if not entries:
        return (
            "package com.grandeur5w.activesound;\n\n"
            "import java.util.Collections;\n"
            "import java.util.List;\n\n"
            "/**\n"
            " * Additional Gen5W vehicle profiles generated by tools/add_vehicle.py.\n"
            " * Do not edit by hand if using tools/add_vehicle.py; edit tools/custom_vehicles.json instead.\n"
            " */\n"
            "final class CustomVehicleProfiles {\n"
            "    private CustomVehicleProfiles() { }\n\n"
            "    static List<VehiclePlatforms.Platform> all() {\n"
            "        return Collections.<VehiclePlatforms.Platform>emptyList();\n"
            "    }\n"
            "}\n"
        )

    lines = [
        "package com.grandeur5w.activesound;",
        "",
        "import com.grandeur5w.systemcompat.FrameworkStateVerifier;",
        "import java.util.ArrayList;",
        "import java.util.Collections;",
        "import java.util.LinkedHashMap;",
        "import java.util.List;",
        "import java.util.Map;",
        "",
        "/**",
        " * Additional Gen5W vehicle profiles generated by tools/add_vehicle.py.",
        " * Do not edit by hand if using tools/add_vehicle.py; edit tools/custom_vehicles.json instead.",
        " */",
        "final class CustomVehicleProfiles {",
        "    private CustomVehicleProfiles() { }",
        "",
        "    static List<VehiclePlatforms.Platform> all() {",
        "        List<VehiclePlatforms.Platform> list = new ArrayList<VehiclePlatforms.Platform>();",
    ]
    for idx, entry in enumerate(entries):
        lines.append(f"        list.add(profile{idx}());")
    lines.extend([
        "        return Collections.unmodifiableList(list);",
        "    }",
    ])

    for idx, entry in enumerate(entries):
        fw = entry["framework"]
        props = entry["properties"]
        adapter = entry["adapter"]
        powertrain = entry["powertrain"]
        gears = int(entry["gears"])
        if adapter == "ioniq5-canfd":
            factory_expr = "Ioniq5NeEvInput.FACTORY"
            actual_gears = 0
            modeled_gears = gears
        elif adapter == "grandeur-classic":
            factory_expr = "GrandeurV039Input.FACTORY"
            actual_gears = gears
            modeled_gears = 0
        else:
            raise ValueError(f"Unsupported adapter: {adapter}")

        lines.extend([
            "",
            f"    private static VehiclePlatforms.Platform profile{idx}() {{",
            "        FrameworkStateVerifier.Manifest framework = new FrameworkStateVerifier.Manifest(",
            "            new FrameworkStateVerifier.Entry[]{",
        ])
        for c_idx, fpath in enumerate(COMMON_FRAMEWORK_FILES):
            item = fw[fpath]
            comma = "," if c_idx < len(COMMON_FRAMEWORK_FILES) - 1 else ""
            lines.append(
                f"                new FrameworkStateVerifier.Entry({java_str(fpath)}, "
                f"{java_str(item['sha256'])}, {int(item['bytes'])}L){comma}"
            )
        jar = fw[AUTO_SVC_JAR]
        odex = fw[AUTO_SVC_ODEX]
        lines.extend([
            "            },",
            f"            new FrameworkStateVerifier.Entry({java_str(AUTO_SVC_JAR)}, "
            f"{java_str(jar['sha256'])}, {int(jar['bytes'])}L),",
            f"            new FrameworkStateVerifier.Entry({java_str(AUTO_SVC_ODEX)}, "
            f"{java_str(odex['sha256'])}, {int(odex['bytes'])}L),",
            "            null",
            "        );",
            "        Map<String, String> identity = new LinkedHashMap<String, String>();",
        ])
        for k in IDENTITY_KEYS:
            lines.append(f"        identity.put({java_str(k)}, {java_str(props[k])});")
        lines.extend([
            f"        return new VehiclePlatforms.Platform({java_str(entry['id'])}, {java_str(entry['label'])},",
            f"                VehiclePlatforms.Powertrain.{powertrain}, 19, identity, framework, {factory_expr},",
            f"                {actual_gears}, {modeled_gears}, VehicleAudioOutput.OEM_MIX_V039, VehiclePerformance.STANDARD,",
            "                Collections.<String>emptySet());",
            "    }",
        ])

    lines.append("}")
    return "\n".join(lines) + "\n"


def cmd_probe(args: argparse.Namespace) -> int:
    subprocess.run([sys.executable, str(PROBE_BUILDER)], check=True)
    if args.usb_dir:
        usb = Path(args.usb_dir).resolve()
        usb.mkdir(parents=True, exist_ok=True)
        for fname in ("NEMESIS.data", "NEMESIS.sh", "probe.jar"):
            shutil.copy2(DIST_PROBE / fname, usb / fname)
        print(f"\nCopied USB probe files to {usb}")
    print("\nNext steps in the car:")
    print("  1. Start the car in READY / ON mode (not just ACC) so CAN frames are active.")
    print("  2. Plug the USB stick into the car's data USB port and confirm execution in NEMESIS.")
    print("  3. During the 30-second capture, briefly tap the accelerator / brake or shift P->D->P if safe.")
    print("  4. Wait ~45 seconds total, unplug the USB, then run:")
    print("     python tools/add_vehicle.py analyze <USB_DRIVE>\\ioniq5-probe")
    return 0


def cmd_analyze(args: argparse.Namespace) -> int:
    result = analyze_probe(Path(args.probe_dir))
    if args.json:
        print(json.dumps(result, indent=2))
        return 1 if result["errors"] else 0

    print("=== Gen5W Vehicle Compatibility Analysis ===")
    print(f"Probe dir:     {result['probeDir']}")
    print(f"Android SDK:   {result['sdk']}  |  ABI: {result['abi'] or 'unknown'}  |  Gen5W family: {result['familyOk']}")
    props = result["properties"]
    print(f"Build product: {props.get('ro.build.product', '<missing>')}")
    print(f"Product name:  {props.get('ro.product.name', '<missing>')}")
    print(f"Part number:   {props.get('sys.product.partnumber', '<missing>')}")
    print(f"Hardware:      {props.get('ro.hardware', '<missing>')}")
    print(f"Framework:     {len(result['framework'])}/{len(REQUIRED_FRAMEWORK_FILES)} required files hashed")
    print(f"Audio params:  {result['audioStreamsFound']} MicomAudioManager streams readable")
    print(f"CAN verdict:   {result['canVerdict']} (CAN-FD batches={result['canfdBatches']}, Classic batches={result['classicBatches']})")
    if result["canfdBatches"] > 0:
        sig = result["egmpSignals"]
        print(
            "E-GMP signals: "
            f"0x00e1(VCU)={sig['0x00e1_vcu_drive']} "
            f"0x00e9(wheels)={sig['0x00e9_wheel_speed']} "
            f"0x0060(cluster)={sig['0x0060_cluster_speed']} "
            f"0x0101(brake)={sig['0x0101_ieb_brake']}"
        )
    if result["alreadyRegistered"]:
        print(f"Status:        Already supported as {result['alreadyRegistered']}")
    if result["warnings"]:
        print("\nWarnings:")
        for w in result["warnings"]:
            print(f"  - {w}")
    if result["errors"]:
        print("\nBlocking errors:")
        for e in result["errors"]:
            print(f"  - {e}")
        return 1

    if result["canVerdict"] in ("COMPATIBLE_EGMP_EV", "COMPATIBLE_CLASSIC_ICE"):
        print("\nReady to generate profile! Run:")
        print(
            f'  python tools/add_vehicle.py generate "{result["probeDir"]}" '
            f'--id {result["suggestedId"]} '
            f'--label "My Gen5W Vehicle" '
            f'--build'
        )
    else:
        print("\nCAN mapping needed before live audio will track RPM/speed:")
        if result["changingCanFdFns"]:
            print("  Changing CAN-FD fns:  " + ", ".join(result["changingCanFdFns"]))
        if result["changingClassicFns"]:
            print("  Changing Classic fns: " + ", ".join(result["changingClassicFns"]))
        print("  Share hscan_summary.txt and probe_report.txt in a GitHub issue to add a CAN decoder,")
        print("  or pass --adapter ioniq5-canfd --allow-unverified-can to test anyway.")
    return 0


def cmd_generate(args: argparse.Namespace) -> int:
    result = analyze_probe(Path(args.probe_dir))
    if result["errors"]:
        print("Cannot generate profile due to blocking errors:", file=sys.stderr)
        for e in result["errors"]:
            print(f"  - {e}", file=sys.stderr)
        return 1

    profile_id = (args.id or result["suggestedId"]).strip().lower()
    if not ID_RE.match(profile_id):
        raise SystemExit(f"error: invalid --id {profile_id!r} (use lowercase a-z, 0-9, ., _, -; 2..64 chars)")
    if any(b["id"] == profile_id for b in BUILTIN_PROFILES):
        raise SystemExit(f"error: --id {profile_id!r} collides with a built-in profile")

    adapter = args.adapter or result["recommendedAdapter"]
    if not adapter:
        if not args.allow_unverified_can:
            raise SystemExit(
                f"error: CAN verdict is {result['canVerdict']}. "
                "Specify --adapter ioniq5-canfd|grandeur-classic with --allow-unverified-can to override."
            )
        adapter = "ioniq5-canfd" if (args.powertrain or result["recommendedPowertrain"]) == "EV" else "grandeur-classic"

    if adapter == "ioniq5-canfd":
        powertrain = "EV"
        gears = args.gears if args.gears is not None else 8
    elif adapter == "grandeur-classic":
        powertrain = "ICE"
        gears = args.gears if args.gears is not None else 6
    else:
        raise SystemExit(f"error: unknown --adapter {adapter!r}")

    if args.powertrain and args.powertrain != powertrain:
        raise SystemExit(
            f"error: --powertrain {args.powertrain} does not match adapter {adapter} (which requires {powertrain})"
        )
    if gears < 1 or gears > 8:
        raise SystemExit("error: --gears must be between 1 and 8")

    entry = {
        "id": profile_id,
        "label": args.label.strip(),
        "powertrain": powertrain,
        "adapter": adapter,
        "gears": gears,
        "properties": {k: result["properties"][k] for k in IDENTITY_KEYS},
        "framework": {k: result["framework"][k] for k in REQUIRED_FRAMEWORK_FILES},
    }

    entries = [e for e in load_custom_registry() if e.get("id") != profile_id]
    entries.append(entry)
    save_custom_registry(entries)
    CUSTOM_JAVA.write_text(render_custom_profiles_java(entries), encoding="utf-8")
    print(f"Registered profile '{profile_id}' ({entry['label']}, {powertrain}, {adapter}, {gears}-speed)")
    print(f"Updated {CUSTOM_REGISTRY} and {CUSTOM_JAVA}")

    if args.build:
        sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or os.path.expandvars(r"%LOCALAPPDATA%\Android\Sdk")
        android_jar = Path(sdk) / "platforms" / "android-19" / "android.jar"
        print("\n[1/3] Running host JDK runtime checks...")
        subprocess.run(
            [sys.executable, str(APP_ROOT / "tests" / "check_runtime.py"), "--android-jar", str(android_jar)],
            check=True,
        )
        print("\n[2/3] Building v1-signed English APK...")
        subprocess.run([sys.executable, str(APP_ROOT / "build_ioniq5_apk.py")], check=True)
        shutil.copy2(
            REPO_ROOT / "dist" / "N-Active-Sound-Studio-Ioniq5-EN-signed.apk",
            PKG_DIR / "app" / "N-Active-Sound-Studio-Ioniq5-EN.apk",
        )
        print("\n[3/3] Packing NEMESIS zip...")
        pack_cmd = [
            sys.executable,
            str(REPO_ROOT / "tools" / "pack_nemesis.py"),
            str(PKG_DIR),
            "-o",
            str(REPO_ROOT / "dist" / "ioniq5.active-sound.zip"),
            "--usb-dir",
            str(Path(args.usb_dir).resolve() if args.usb_dir else (REPO_ROOT / "dist" / "usb")),
        ]
        subprocess.run(pack_cmd, check=True)
        print("\nBuild & package complete!")
    return 0


def cmd_list(_args: argparse.Namespace) -> int:
    print("Built-in profiles:")
    for b in BUILTIN_PROFILES:
        print(f"  - {b['id']}  |  {b['label']}  |  {b['powertrain']}  |  {b['adapter']}")
    custom = load_custom_registry()
    print("\nCustom profiles (tools/custom_vehicles.json):")
    if not custom:
        print("  (none)")
    else:
        for c in custom:
            print(f"  - {c['id']}  |  {c['label']}  |  {c['powertrain']}  |  {c['adapter']} ({c['gears']}-spd)")
    return 0


def cmd_remove(args: argparse.Namespace) -> int:
    entries = load_custom_registry()
    kept = [e for e in entries if e.get("id") != args.id]
    if len(kept) == len(entries):
        raise SystemExit(f"error: custom profile {args.id!r} not found")
    save_custom_registry(kept)
    CUSTOM_JAVA.write_text(render_custom_profiles_java(kept), encoding="utf-8")
    print(f"Removed custom profile '{args.id}' and regenerated {CUSTOM_JAVA}")
    return 0


def run_self_test() -> int:
    with tempfile.TemporaryDirectory(prefix="add-vehicle-test-") as td:
        pdir = Path(td) / "ioniq5-probe"
        pdir.mkdir()
        fake_sha = "a" * 64
        (pdir / "probe_report.txt").write_text(
            "=== IONIQ 5 GEN5W READ-ONLY PROBE ===\n"
            "sdk=19 abi=armeabi-v7a kernel=3.10.0\n"
            "--- PROPERTIES ---\n"
            "ro.build.fingerprint=kia/wp_daudioplus_kia_eu/wp_daudioplus_kia_eu:4.4.2/KVT49L/eng.vmadmin.20260601:user/dev-keys\n"
            "ro.product.name=wp_daudioplus_cvev23_eu\n"
            "ro.build.version.incremental=eng.vmadmin.20260601\n"
            "ro.build.version.release=4.4.2\n"
            "ro.hardware=tcc803x\n"
            "ro.build.product=CVEV23.EUR.0000.V016.001.260601\n"
            "sys.product.partnumber=96560CV100\n"
            "--- FRAMEWORK HASHES ---\n"
            + "".join(f"{f} | bytes=12345 | sha256={fake_sha}\n" for f in REQUIRED_FRAMEWORK_FILES)
            + "--- OEM FEATURES ---\n"
            "Feature.com.hkmc.hardware.ev=true\n"
            "--- MICOM AUDIO MANAGER (READ-ONLY) ---\n"
            "streamParam(13) [StreamTypeParameter]: type=13\n",
            encoding="utf-8",
        )
        (pdir / "hscan_summary.txt").write_text(
            "=== @hscan_mux CAPTURE SUMMARY ===\n"
            "status=ok err=\n"
            "--- CAN-FD (2-byte MICOM fn) ---\n"
            "validFrames=500 hscanFrames=500 completeBatches=500 malformedBatches=0 checksumErrors=0 uniqueFns=4\n"
            "fn=0x0060 count=200 len=8 changed=true first=0000000000000000 last=0000000000001000 diff=0000000000001000\n"
            "fn=0x00e1 count=500 len=8 changed=true first=0000000000000000 last=0000000005300000 diff=0000000005300000\n"
            "fn=0x00e9 count=500 len=8 changed=true first=0000000000000000 last=1000100010001000 diff=1000100010001000\n"
            "fn=0x0101 count=500 len=8 changed=false first=0000000000000000 last=0000000000000000 diff=0000000000000000\n"
            "--- CLASSIC CAN (1-byte MICOM fn) ---\n"
            "validFrames=500 hscanFrames=500 completeBatches=0 malformedBatches=500 checksumErrors=0 uniqueFns=0\n",
            encoding="utf-8",
        )
        res = analyze_probe(Path(td))
        assert not res["errors"], f"Unexpected errors: {res['errors']}"
        assert res["canVerdict"] == "COMPATIBLE_EGMP_EV", f"Unexpected verdict: {res['canVerdict']}"
        assert res["recommendedAdapter"] == "ioniq5-canfd"
        assert res["suggestedId"] == "cvev23-eur-0000-v016-001-260601"

        entry = {
            "id": "kia-ev6-eu-v016",
            "label": "Kia EV6 (EU)",
            "powertrain": "EV",
            "adapter": "ioniq5-canfd",
            "gears": 8,
            "properties": res["properties"],
            "framework": res["framework"],
        }
        java_src = render_custom_profiles_java([entry])
        assert "Kia EV6 (EU)" in java_src
        assert "Ioniq5NeEvInput.FACTORY" in java_src
        assert "VehiclePlatforms.Powertrain.EV" in java_src

        # Compile the generated Java in an isolated temp dir if Android SDK is present
        sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or os.path.expandvars(r"%LOCALAPPDATA%\Android\Sdk")
        android_jar = Path(sdk) / "platforms" / "android-19" / "android.jar"
        if android_jar.is_file():
            test_src = Path(td) / "src"
            shutil.copytree(APP_ROOT / "app" / "src", test_src)
            (test_src / "com" / "grandeur5w" / "activesound" / "CustomVehicleProfiles.java").write_text(
                java_src, encoding="utf-8"
            )
            classes = Path(td) / "classes"
            classes.mkdir()
            javac = shutil.which("javac")
            if javac:
                subprocess.run(
                    [
                        javac, "-encoding", "UTF-8", "-source", "8", "-target", "8",
                        "-Xlint:-options", "-bootclasspath", str(android_jar),
                        "-sourcepath", str(test_src), "-d", str(classes),
                        str(test_src / "com" / "grandeur5w" / "activesound" / "VehiclePlatforms.java"),
                    ],
                    check=True,
                )
    print("ADD_VEHICLE_SELF_TEST_OK")
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test", action="store_true", help="Run built-in self-test")
    sub = parser.add_subparsers(dest="cmd")

    p_probe = sub.add_parser("probe", help="Build the read-only USB probe stick")
    p_probe.add_argument("--usb-dir", help="Optional USB drive root to copy probe files into")
    p_probe.set_defaults(func=cmd_probe)

    p_analyze = sub.add_parser("analyze", help="Analyze a collected probe folder")
    p_analyze.add_argument("probe_dir", help="Path to ioniq5-probe folder (or USB root containing it)")
    p_analyze.add_argument("--json", action="store_true", help="Print machine-readable JSON")
    p_analyze.set_defaults(func=cmd_analyze)

    p_gen = sub.add_parser("generate", help="Register a vehicle profile from a probe folder")
    p_gen.add_argument("probe_dir", help="Path to ioniq5-probe folder (or USB root containing it)")
    p_gen.add_argument("--id", help="Short lowercase profile id (default derived from ro.build.product)")
    p_gen.add_argument("--label", required=True, help="Human-readable vehicle name, e.g. '2024 EU Ioniq 5'")
    p_gen.add_argument("--adapter", choices=("ioniq5-canfd", "grandeur-classic"), help="Override CAN input adapter")
    p_gen.add_argument("--powertrain", choices=("EV", "ICE"), help="Override powertrain")
    p_gen.add_argument("--gears", type=int, help="Forward gears (default 8 for EV e-Shift, 6 for ICE)")
    p_gen.add_argument("--allow-unverified-can", action="store_true", help="Allow generation even if CAN IDs were not auto-matched")
    p_gen.add_argument("--build", action="store_true", help="Also run tests, build signed EN APK, and pack NEMESIS zip")
    p_gen.add_argument("--usb-dir", help="Optional USB drive root to write installable NEMESIS files into (with --build)")
    p_gen.set_defaults(func=cmd_generate)

    p_list = sub.add_parser("list", help="List built-in and custom vehicle profiles")
    p_list.set_defaults(func=cmd_list)

    p_rm = sub.add_parser("remove", help="Remove a custom vehicle profile by id")
    p_rm.add_argument("id", help="Custom profile id to remove")
    p_rm.set_defaults(func=cmd_remove)

    args = parser.parse_args(argv)
    if args.self_test:
        return run_self_test()
    if not args.cmd:
        parser.print_help()
        return 0
    return args.func(args)


if __name__ == "__main__":
    sys.exit(main())
