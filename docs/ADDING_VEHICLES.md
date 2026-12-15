# Adding Support for Other Gen5W Vehicles

N Active Sound Studio verifies your exact head-unit firmware fingerprint and `/system/framework` SHA-256 hashes before opening the OEM audio route or reading CAN data. Out of the box, it includes profiles for:

- **2023 US Hyundai Ioniq 5 SEL** (`neev23-usa-v015-260507` — Gen3 CAN-FD EV)
- **Korean Grandeur IGPE 3.0 LPI** (`igpe21-kor-v039-260902` — Classic CAN ICE)

Owners of **other Android-based Gen5W (`S5W_M`)** vehicles (e.g., EU/KR/CA Ioniq 5, Ioniq 6, Kia EV6, Genesis GV60, or other Gen5W EV/ICE models running NEMESIS) can add their vehicle in 3 steps using `tools/add_vehicle.py`.

---

## Requirements

- **Head unit:** Android Gen5W Navigation (`S5W_M`, Android 4.4.2 / API 19, `armeabi-v7a`) with [NEMESIS](https://github.com/xwtk/hmg_nemesis) 1.17.3+ installed. (`S5W_L` Linux units are not supported.)
- **PC:** Python 3.9+, JDK 8+, and Android SDK (`platforms/android-19/android.jar` + `build-tools`).
- **USB drive:** FAT32 or exFAT stick.

---

## Step 1: Collect a Read-Only Probe From Your Car

Build the probe and copy it onto a USB stick (replace `E:\` with your USB drive):

```powershell
python tools/add_vehicle.py probe --usb-dir E:\
```

In the car:
1. Turn the car **ON / READY** (not just ACC) so the CAN bus is actively broadcasting.
2. Plug the USB stick into the data USB port and confirm execution in NEMESIS.
3. During the 30-second passive capture, briefly tap the accelerator / brake or shift `P -> D -> P` if safe so changing CAN bytes are recorded.
4. Wait ~45 seconds total, then unplug the USB stick. It will contain an `ioniq5-probe/` folder.

> The probe is **100% read-only**: it never writes to CAN, `/system`, or audio state.

---

## Step 2: Analyze Your Car's Compatibility

Run `analyze` on the folder from your USB stick:

```powershell
python tools/add_vehicle.py analyze E:\ioniq5-probe
```

The tool checks:
- Android SDK (`19`), CPU ABI (`armeabi-v7a`), and Gen5W hardware family (`wp_daudioplus_*` + `tcc803x`/`tcc897x`)
- All 7 head-unit identity properties (`ro.build.product`, `ro.build.fingerprint`, `sys.product.partnumber`, etc.)
- Exact byte size and SHA-256 of all 7 `/system/framework` + `/system/bin/hscand` files
- `MicomAudioManager` OEM audio stream parameters
- Passive `@hscan_mux` CAN capture:
  - **`COMPATIBLE_EGMP_EV`**: Standard E-GMP Gen3 CAN-FD signals (`0x00e1` VCU pedal/gear/drive mode + `0x00e9`/`0x0060` speed) detected — works directly with the 8-speed e-Shift + Direct EV + Evolution synth model.
  - **`COMPATIBLE_CLASSIC_ICE`**: Classic 1-byte CAN stream detected — uses the `GrandeurV039Input` ICE adapter.
  - **`NEEDS_CAN_MAPPING`**: Prints the changing CAN function IDs so you can open an issue with `probe_report.txt` and `hscan_summary.txt` to add a decoder for your car.

---

## Step 3: Generate Profile, Build APK & Pack for USB

If `analyze` reports `COMPATIBLE_EGMP_EV` or `COMPATIBLE_CLASSIC_ICE`, generate your profile and build the installable NEMESIS package in one command:

```powershell
python tools/add_vehicle.py generate E:\ioniq5-probe `
  --id ioniq5-eu-v016 `
  --label "2024 EU Hyundai Ioniq 5" `
  --build `
  --usb-dir E:\
```

This automatically:
1. Saves your profile to `tools/custom_vehicles.json` and regenerates `CustomVehicleProfiles.java`.
2. Runs the host JDK runtime verification suite (`check_runtime.py`).
3. Builds and v1-signs the English APK (`build_ioniq5_apk.py`).
4. Packs `dist/ioniq5.active-sound.zip` and writes the installable `NEMESIS.data` + `packages/ioniq5.active-sound.zip` to your USB drive (`--usb-dir`).

### Managing Custom Profiles

```powershell
# List built-in and custom profiles
python tools/add_vehicle.py list

# Remove a custom profile
python tools/add_vehicle.py remove ioniq5-eu-v016
```
