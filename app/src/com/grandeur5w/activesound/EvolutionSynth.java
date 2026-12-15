package com.grandeur5w.activesound;

/**
 * Real-time procedural synthesizer inspired by Hyundai Ioniq 5 N "Evolution" mode
 * (RN22e / N 2025 Vision GT): warm low-end electric body, musical fifth + detuned
 * dual-motor octave chord, load-reactive harmonic bloom, and zero broadband hiss.
 */
final class EvolutionSynth {
    static volatile boolean enabled = false;

    private static final double TWO_PI = 2.0 * Math.PI;
    private static final double INV_RATE = 1.0 / LabDSP.RATE;
    // Gentle 1-pole warmth filter (~2.2 kHz) so upper harmonics stay smooth on car speakers
    private static final double LP_ALPHA = 1.0 - Math.exp(-TWO_PI * 2200.0 / LabDSP.RATE);
    // Slightly faster load smoothing for responsive pedal swell
    private static final double LOAD_ALPHA = 1.0 - Math.exp(-1.0 / (0.045 * LabDSP.RATE));

    private double rpm = Ioniq5VirtualRpmModel.IDLE_RPM;
    private double throttle = 0.0;
    private double load = 0.0;
    private double gain = 0.0;
    private boolean initialized = false;
    private int gear = 0;
    private int shiftRemaining = 0;

    // 6 phase-continuous oscillators: fundamental, 5th, dual-motor octave (L/R detune), 3rd, 4th
    private double p1, p15, p2a, p2b, p3, p4;
    private double lpState = 0.0;

    void reset() {
        initialized = false;
        gain = 0.0;
        load = 0.0;
        gear = 0;
        shiftRemaining = 0;
        p1 = p15 = p2a = p2b = p3 = p4 = 0.0;
        lpState = 0.0;
    }

    void state(double targetRpm, double targetThrottle, int g, boolean on) {
        if (!initialized) {
            rpm = targetRpm;
            throttle = targetThrottle;
            load = targetThrottle;
            initialized = true;
        }
        if (g > 0 && gear > 0 && g != gear && on) {
            shiftRemaining = 2640; // ~55 ms crisp torque-cut pulse on e-Shift gear change
        }
        gear = g;
    }

    void render(float[] out, int count, double targetRpm, double targetThrottle, double wantedGain, boolean on) {
        double targetGain = on && targetRpm >= 100.0 ? wantedGain : 0.0;
        for (int i = 0; i < count; i++) {
            rpm += (targetRpm - rpm) * LabDSP.ALPHA;
            throttle += (targetThrottle - throttle) * LabDSP.ALPHA;
            load += (targetThrottle - load) * LOAD_ALPHA;
            gain += (targetGain - gain) * LabDSP.ALPHA;
            if (targetGain == 0.0 && gain < 1e-12) {
                gain = 0.0;
                out[i] = 0f;
                continue;
            }

            // Normalized RPM 0..1 across idle..redline
            double n = LabDSP.clamp((rpm - Ioniq5VirtualRpmModel.IDLE_RPM)
                    / (Ioniq5VirtualRpmModel.REDLINE_RPM - Ioniq5VirtualRpmModel.IDLE_RPM), 0.0, 1.15);

            // Base fundamental frequency: 58 Hz at low roll -> 238 Hz at redline (smooth musical curve)
            double f0 = 58.0 + 180.0 * Math.pow(Math.max(0.0, n), 1.08);

            // Advance phase-continuous oscillators
            double step = f0 * INV_RATE;
            p1 = wrap(p1 + step);
            p15 = wrap(p15 + step * 1.5);          // Perfect 5th (RN22e harmonic chord)
            p2a = wrap(p2a + step * 1.994);        // Dual-motor octave chorus A
            p2b = wrap(p2b + step * 2.006);        // Dual-motor octave chorus B
            p3 = wrap(p3 + step * 3.0);            // Octave + 5th power harmonic
            p4 = wrap(p4 + step * 4.0);            // Upper shimmer under load

            double s1 = Math.sin(TWO_PI * p1);
            double s15 = Math.sin(TWO_PI * p15);
            double s2 = 0.5 * (Math.sin(TWO_PI * p2a) + Math.sin(TWO_PI * p2b));
            double s3 = Math.sin(TWO_PI * p3);
            double s4 = Math.sin(TWO_PI * p4);

            // Load-driven harmonic blend: warm/deep on coast/regen, richer & punchier on throttle
            double body = s1 * (0.46 + 0.14 * load);
            double fifth = s15 * (0.16 + 0.14 * load) * (0.35 + 0.65 * Math.min(1.0, n * 1.4));
            double octave = s2 * (0.24 + 0.16 * load);
            double upper = (s3 * 0.13 + s4 * 0.07) * (0.18 + 0.82 * load) * (0.25 + 0.75 * Math.min(1.0, n));

            double raw = body + fifth + octave + upper;
            // Gentle soft-clipping for warm analog-synth richness under acceleration
            double drive = 1.0 + 0.75 * load;
            double shaped = Math.tanh(raw * drive) / drive;

            // Smooth 2.2 kHz warmth filter
            lpState += (shaped - lpState) * LP_ALPHA;

            double shift = shiftRemaining > 0
                    ? 1.0 - 0.22 * Math.sin((1.0 - shiftRemaining-- / 2640.0) * Math.PI)
                    : 1.0;

            // Match LabDSP stem level before LabMixer's outputGain (128x) so it never overdrives the compressor.
            double sample = lpState * gain * 0.035 * shift;
            if (Math.abs(sample) > 0.85) {
                sample = Math.copySign(Math.min(0.9799999, 0.85 + 0.13 * Math.tanh((Math.abs(sample) - 0.85) / 0.13)), sample);
            }
            out[i] = (float) sample;
        }
    }

    private static double wrap(double p) {
        return p >= 1.0 ? p - (int) p : p;
    }
}
