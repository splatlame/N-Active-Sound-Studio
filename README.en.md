# N Active Sound Studio — 2023 Ioniq 5 SEL (NE EV) Fork

[한국어](README.md) · Upstream: [L3V3L-Z3R0/N-Active-Sound-Studio](https://github.com/L3V3L-Z3R0/N-Active-Sound-Studio) (`v0.11.0-en`)

This fork adds **2023 US Hyundai Ioniq 5 SEL (NE EV)** support alongside the original 2020 Hyundai Grandeur IGPE profile, using a read-only Gen3 CAN-FD input adapter and an 8-speed N-style virtual gearbox.

## What this fork adds (Ioniq 5 NE EV)

- **Vehicle profile (`Ioniq5NeEvV015`):** Matches `wp_daudioplus_neev23_us` / `NEEV23.USA.0000.V015.012.260507` (part number `96560GI700`, Gen5W `tcc803x`, Android 4.4.2 / API 19) with verified factory framework hashes.
- **Read-only Gen3 CAN-FD input (`Ioniq5NeEvInput` + `HscanFrameDecoder`):** Decodes 16-bit CAN-FD batches from `@hscan_mux` with zero CAN writes:
  - `0x00e1`: accelerator pedal (`0..100%`), gear selector (`P`/`R`/`N`/`D`), drive mode (`Eco` / `Normal` / `Sport`)
  - `0x00e9`: 4-wheel speed (`0.03125 km/h` per LSB), with `0x0060` cluster speed fallback
  - `0x0101`: brake switch and hydraulic brake pressure (`0.1 bar` per LSB)
- **8-speed `e-Shift` & `Direct EV` modes (`Ioniq5VirtualRpmModel`):**
  - **e-Shift (default):** 8-speed virtual wet-DCT gearbox with Eco/Normal/Sport shift maps, downshift rev-matching under braking, live `D1`–`D8` gear and gear-change telemetry, and stationary revving in `P`/`N`.
  - **Direct EV:** Smooth single-speed continuous pitch curve tied to speed and throttle.
  - Toggleable live from the main studio screen (`e-Shift` / `Direct EV`), synced over `StudioWire` and saved in preferences.
- **EV low-speed coast resynthesis & `Evolution` synth (`EvCoastWhine`, `EvolutionSynth`):** Smooth low-speed EV pitch-down when coasting and an optional real-time Ioniq 5 N Evolution EV synthesizer toggle on the main screen.
- **Fast boot & Auto-start on startup:**
  - NEMESIS early-boot service (`packages/ioniq5-active-sound/svc/autostart.sh`) starts `PortService` as soon as Android's `activity` service is up (well before `BOOT_COMPLETED`) on both cold boot and QuickBoot.
  - Fast cached sound-pack verification and in-process framework hash caching cut boot-to-audio latency.
  - **Auto-start** toggle on the Home screen (ON by default) automatically starts sound once the pack and CAN-FD stream are ready, while respecting manual power-off during a drive.
- **Add other Gen5W models (`tools/add_vehicle.py`):** Read-only USB probe + CLI to analyze other Gen5W (`S5W_M`) head units, generate a `CustomVehicleProfiles` entry, and build a ready-to-install NEMESIS package — see [Adding Other Gen5W Vehicles](docs/ADDING_VEHICLES.md).
- **Host tests (`Ioniq5ProfileChecks`):** Wired into `tests/check_runtime.py` to verify profile resolution, 8-speed pull/braking/mid-drive mode switching, `StudioWire` contracts, wake triggers, and gear labels.

## Install on a 2023 US Ioniq 5 SEL (NEMESIS)

### Requirements
- **Vehicle / Head Unit:** 2023 US Hyundai Ioniq 5 SEL with Gen5W (`S5W_M`), part number `96560GI700`, firmware `NEEV23.USA.0000.V015.012.260507`. *(Other years, trims, regions, or firmware builds will open in compatibility-report mode until a matching profile is added.)*
- **Platform:** [NEMESIS](https://github.com/xwtk/hmg_nemesis) 1.17.3 or newer installed on the head unit.
- **USB drive:** FAT32 or exFAT with at least ~2.5 GB free.

### Steps
1. **Download the release files** from this fork's [Releases](https://github.com/splatlame/N-Active-Sound-Studio/releases) page:
   - `NEMESIS.data`
   - `ioniq5-active-sound.zip`
2. **Download the 600-car English sound packs** from upstream's [`v0.11.0-en` release](https://github.com/L3V3L-Z3R0/N-Active-Sound-Studio/releases/tag/v0.11.0-en) (`N-Active-Sound-Studio-0.11.0-Grandeur-Full-EN.zip`) and extract these two pack files:
   - `studio-39x600-f9be664bfb38a709.aspack`
   - `studio-assets-53bd3039d6217198.zip`
3. **Arrange the USB drive** like this:
   ```text
   USB_ROOT/
   ├── NEMESIS.data
   ├── packages/
   │   └── ioniq5-active-sound.zip
   └── ActiveSound/
       └── packs/
           ├── studio-39x600-f9be664bfb38a709.aspack
           └── studio-assets-53bd3039d6217198.zip
   ```
4. **Install in the car:** Plug the USB drive into the head unit's data USB port and install **N Active Sound Studio (Ioniq 5)** in NEMESIS Package Manager. The installer copies the sound packs to `/storage/upgrade/active-sound/packs` (and skips re-copying them on future updates).
5. **Launch & enjoy:** Open **N Active Sound Studio**, wait for the one-time pack verification to finish, pick a vehicle/sound, and use the `e-Shift` / `Direct EV` toggle on the main screen to switch between 8-speed virtual shifting and single-speed EV pitch.

---

## Original N Active Sound Studio Overview

N Active Sound Studio (N ASS) plays engine and exhaust sounds through the factory speakers in the Hyundai Grandeur. It follows measured engine RPM and accelerator position. Gear changes from the transmission trigger shift sounds when the selected sound configuration includes them.

Version **0.11.0** targets the **2020 Grandeur IGPE 3.0 LPI** with a Korean Gen5W head unit, part number `96560G8JA0`, running `IGPE21.KOR.S5W_M.V039.001.260902`. The 600 cars in the sound catalog are choices you can listen to on this Grandeur.

## Install the English edition

Use `N-Active-Sound-Studio-0.11.0-Grandeur-Full-EN.zip`. The maintainer publishes the English package under the `v0.11.0-en` release tag. It includes the signed app and both packs. Use a USB drive with NEMESIS Manager, or install to the head unit’s internal storage from a computer with ADB. [English release](https://github.com/L3V3L-Z3R0/N-Active-Sound-Studio/releases/tag/v0.11.0-en) · [Installation guide](docs/grandeur-install.en.md)

The official Korean and English editions share the app ID, signing certificate and packs. You can install either edition over the other and keep your profiles and presets.

## Set the volume

The Grandeur plays N ASS through the factory navigation guidance volume channel. Changing the guidance level in the navigation settings also changes how loud N ASS sounds. To keep route instructions at your usual level, use the app’s master volume to adjust the engine and exhaust together. A dedicated output channel with independent volume control is under investigation.

## Choose a sound

Select a brand and a car. The main screen shows its picture and specifications. Open **Sound configuration** to see the available choices. The default configuration appears first, followed by Sound Type 01 and Sound Type 02. The full release has **39 brands, 600 cars and 1,774 sound configurations**.

- **Engine and exhaust** have independent power and volume controls. Preview either channel on its own. When more than one recording is available, select it by number.
- **Interior and exterior sound** change the balance between the engine, exhaust and transmission. Cars with matching data also use different filters and reverb.
- **15 presets** store the car, sound configuration, effects and master volume. Tap a saved preset on the main screen to recall it and turn the sound on.
- **Effects** include turbo spool, blow-off, backfire, overrun pops and burbles, anti-lag, shift crack, transmission whine, supercharger whine, the rev limiter and EV motor/reverse sounds. Availability depends on the car and its sound configuration. Each effect has its own controls and reset button. For example, you can change how often overrun pops fire and how long a burst lasts. Turbo and supercharger effects respond to RPM and pedal input.

## Try REV while parked

Stop the car and select P or N, then turn on REV mode. The simulated engine idles at 680 RPM. Hold REV for 60% throttle and automatic shifts, release it to coast, or hold REV Brake for faster deceleration. You can compare shift sounds and overrun settings without driving.

## Build from source

Install Python 3.9 or later, JDK 17 or later, Android SDK Platform 19, Android SDK Build-Tools with aapt2 and D8, and Android NDK r25c. Set `JAVA_HOME` and `ANDROID_HOME` and run the following from the project directory.

```sh
python3 build.py --language en
```

The default source build generates a small catalog for a fictional **Studio Coupe 01**, with synthesized idle, acceleration and deceleration recordings for both engine and exhaust. It writes an unsigned APK to `build/Studio-unsigned.apk` and the two matching packs to `build/packs/`. The Korean interface is the default when you omit the language option. Use Android SDK zipalign and apksigner when preparing your own signed release.

To check vehicle profiles, saved selections, REV controls and the generated catalog, put `java` and `javac` on your path and run these checks.

```sh
python3 tests/check_runtime.py
python3 -m unittest discover -s demo
```

### Build with your own catalog

If you maintain a catalog, pass its embedded assets directory to the builder. Its audio pack and screen data pack must match the names and hashes recorded in the APK.

```sh
python3 build.py --language en --assets ./owner-inputs/assets --output ./build/full/Studio-unsigned.apk
```

On the head unit, the app reads these packs from `/storage/upgrade/active-sound/packs` or `/storage/usb0/ActiveSound/packs`.

## Add another vehicle

Developers are welcome to add support for ICE, electric and hybrid vehicles in their forks. Start with the compatibility report in the app’s storage screen and the vehicle profile used by the Grandeur. If you want your changes in the main project, open a pull request against `main` with the vehicle, firmware and test results. The maintainer reviews and merges the change. [Vehicle contribution guide](CONTRIBUTING.en.md)
