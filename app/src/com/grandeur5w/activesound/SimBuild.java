package com.grandeur5w.activesound;

/** Emulator/PC simulator mode. Always false in car builds; enabled only via build_ioniq5_apk.py --sim. */
final class SimBuild {
    static final boolean ENABLED = false;
    private SimBuild() { }
}
