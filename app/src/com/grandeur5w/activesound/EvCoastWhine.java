package com.grandeur5w.activesound;

import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Arrays;

/**
 * Low-speed EV coast & launch engine (0..handoff RPM) matched to the measured harmonic spectrum
 * of the real Ioniq 5 N acc 2919 / dec 3087 recordings, blended with a steady-speed (1.0x)
 * real-car texture bed so it never sounds like a slowed-down vinyl record OR a generic synth.
 * Winds down naturally to 0 Hz with no early volume taper (only fading in the final 0..180 RPM).
 */
final class EvCoastWhine {
    private static final double TWO_PI = 2.0 * Math.PI;
    private static final double INV_RATE = 1.0 / LabDSP.RATE;
    // Wheel-speed to 1st-gear equivalent motor RPM: (kph*1000/60/2.285)*3.714*3.85
    private static final double KPH_TO_MOTOR_RPM = 104.22;
    // Smooth ~55 ms pitch tracking so speed transitions feel organic without turntable whip
    private static final double PITCH_ALPHA = 1.0 - Math.exp(-1.0 / (0.055 * LabDSP.RATE));
    // RMS of the unscaled acc/dec harmonic sums (for exact 0 dB loudness match to the real bank)
    private static final double ACC_NORM_RMS = 0.772;
    private static final double DEC_NORM_RMS = 0.833;
    // Band-limit for steady-rate car texture bed (~280 Hz HP / ~1400 Hz LP)
    private static final double TEX_HP_R = Math.exp(-TWO_PI * 280.0 * INV_RATE);
    private static final double TEX_LP_A = 1.0 - Math.exp(-TWO_PI * 1400.0 * INV_RATE);

    private LabDSP.Bank bank;
    private float[] texPcm;
    private double texStep = 1.0, texPos = 0.0;
    private double accTargetRms = 0.095, decTargetRms = 0.075;

    private double motorRpm = 0.0;
    private double smoothedThrottle = 0.0;
    private double authorGain = 1.0;
    private double gain = 0.0;
    private boolean initialized = false;

    // Phase-continuous oscillators for the real Ioniq 5 N acc 2919 / dec 3087 harmonic orders
    private double p1, p117, p125, p135, p156, p176, p2, p4, p617, p858;
    private double texHpIn = 0.0, texHpOut = 0.0, texLp = 0.0;
    private double lpZ1 = 0.0, lpZ2 = 0.0, lpZ3 = 0.0, lpZ4 = 0.0;

    /** Measures the bank's lowest clean acc/dec RMS and grabs a steady-rate texture loop off-thread. */
    void attach(LabDSP.Bank electricBank) {
        bank = electricBank;
        texPcm = null;
        texStep = 1.0;
        texPos = 0.0;
        accTargetRms = 0.095;
        decTargetRms = 0.075;
        if (electricBank == null || electricBank.voices == null) return;

        LabDSP.Voice lowAcc = null;
        LabDSP.Voice lowDec = null;
        for (LabDSP.Voice v : electricBank.voices) {
            if (v == null || v.rpm <= 0.0 || v.end - v.start < 16) continue;
            if ("acc".equals(v.role) && (lowAcc == null || v.rpm < lowAcc.rpm)) lowAcc = v;
            if ("dec".equals(v.role) && (lowDec == null || v.rpm < lowDec.rpm)) lowDec = v;
        }
        float[] accLoop = lowAcc != null ? extractLoop(lowAcc) : null;
        float[] decLoop = lowDec != null ? extractLoop(lowDec) : null;
        if (accLoop != null) {
            accTargetRms = Math.max(0.01, measureRms(accLoop) * lowAcc.gain);
            texPcm = accLoop;
            texStep = lowAcc.rate * INV_RATE;
            texPos = accLoop.length * 0.5;
        }
        if (decLoop != null) {
            decTargetRms = Math.max(0.01, measureRms(decLoop) * lowDec.gain);
            if (texPcm == null) {
                texPcm = decLoop;
                texStep = lowDec.rate * INV_RATE;
                texPos = decLoop.length * 0.5;
            }
        } else if (accLoop != null) {
            decTargetRms = accTargetRms * 0.82;
        }
        if (accLoop == null && decLoop != null) {
            accTargetRms = decTargetRms * 1.15;
        }
        reset();
    }

    boolean hasSamples() {
        return texPcm != null;
    }

    /** Resets envelopes and oscillator/filter state while keeping the calibrated bank parameters. */
    void reset() {
        motorRpm = 0.0;
        smoothedThrottle = 0.0;
        authorGain = 1.0;
        gain = 0.0;
        initialized = false;
        p1 = p117 = p125 = p135 = p156 = p176 = p2 = p4 = p617 = p858 = 0.0;
        texHpIn = texHpOut = texLp = 0.0;
        lpZ1 = lpZ2 = lpZ3 = lpZ4 = 0.0;
        if (texPcm != null) texPos = texPcm.length * 0.5;
    }

    /**
     * Mixes the low-speed EV motor wind-down additively into `out` at LabDSP stem level.
     * `sampleFade` is the main LabDSP EV bank's gain (0..1) so we complement it with equal power.
     */
    void renderAdd(float[] out, int count, double rpm, Double speedKph, double throttle,
                   double stemVolume, double sampleFade, boolean on) {
        double kph = speedKph != null ? speedKph.doubleValue() : 0.0;
        double targetMotorRpm;
        if (!on) {
            targetMotorRpm = 0.0;
        } else if (kph > 0.5) {
            // Moving: lock pitch strictly to wheel speed (capped by virtual RPM for 1:1 handoff)
            // so pedal taps blend acc/dec torque naturally without scratching pitch.
            targetMotorRpm = Math.min(3600.0, Math.min(rpm, kph * KPH_TO_MOTOR_RPM));
        } else {
            double creepRpm = kph > 0.05 ? kph * KPH_TO_MOTOR_RPM : 0.0;
            double revRpm = Math.min(rpm, Math.max(0.0, (rpm - Ioniq5VirtualRpmModel.IDLE_RPM) * 2.1));
            targetMotorRpm = Math.min(3600.0, Math.max(creepRpm, revRpm));
        }

        // No early volume taper: only roll off in the final 0..180 RPM (~0..1.7 km/h) as the car stops.
        double stopEnv = LabDSP.clamp(targetMotorRpm / 180.0, 0.0, 1.0);
        stopEnv = stopEnv * stopEnv * (3.0 - 2.0 * stopEnv);

        // Equal-power handoff complement to the main LabDSP bank (1.0 when bank is 0, 0.0 when bank is 1)
        double handoff = Math.sqrt(Math.max(0.0, 1.0 - sampleFade * sampleFade));
        double targetGain = on ? stemVolume * stopEnv * handoff : 0.0;
        double clampedThrottle = LabDSP.clamp(throttle, 0.0, 1.0);
        double targetAuthor = bank != null ? bank.target(clampedThrottle) : 1.0;

        if (!initialized) {
            motorRpm = targetMotorRpm;
            smoothedThrottle = clampedThrottle;
            authorGain = targetAuthor;
            initialized = true;
        }

        double accScale = accTargetRms / ACC_NORM_RMS;
        double decScale = decTargetRms / DEC_NORM_RMS;

        for (int i = 0; i < count; i++) {
            motorRpm += (targetMotorRpm - motorRpm) * PITCH_ALPHA;
            smoothedThrottle += (clampedThrottle - smoothedThrottle) * LabDSP.ALPHA;
            authorGain += (targetAuthor - authorGain) * LabDSP.ALPHA;
            gain += (targetGain - gain) * LabDSP.ALPHA;
            if (targetGain == 0.0 && gain < 1e-9) {
                gain = 0.0;
                continue;
            }

            // Measured Ioniq 5 N fundamental: f1 = motorRpm * 0.050 (146.0 Hz @ 2919 RPM, 154.4 Hz @ 3087 RPM)
            double f1 = Math.max(1.0, motorRpm * 0.050);
            double step = f1 * INV_RATE;
            p1 = wrap(p1 + step);
            p117 = wrap(p117 + step * 1.166);
            p125 = wrap(p125 + step * 1.250);
            p135 = wrap(p135 + step * 1.350);
            p156 = wrap(p156 + step * 1.560);
            p176 = wrap(p176 + step * 1.760);
            p2 = wrap(p2 + step * 2.000);
            p4 = wrap(p4 + step * 4.000);
            p617 = wrap(p617 + step * 6.167);
            p858 = wrap(p858 + step * 8.583);

            double s1 = Math.sin(TWO_PI * p1);
            double s156 = Math.sin(TWO_PI * p156);
            double s2 = Math.sin(TWO_PI * p2);
            double s4 = Math.sin(TWO_PI * p4);
            double hiEnv = LabDSP.clamp(motorRpm / 420.0, 0.0, 1.0);

            // Measured acc 2919 spectrum (dominant 1.0x body + 1.56x gear order + 8.58x inverter whine)
            double accSig = (s1
                    + s156 * 0.40
                    + Math.sin(TWO_PI * p125) * 0.09
                    + s2 * 0.08
                    + Math.sin(TWO_PI * p176) * 0.07
                    + s4 * 0.07
                    + Math.sin(TWO_PI * p858) * (0.09 * hiEnv)) * accScale;

            // Measured dec 3087 spectrum (1.0x body + 1.56x regen order + 1.17x/1.35x/1.76x body + 6.17x whine)
            double decSig = (s1
                    + s156 * 0.58
                    + Math.sin(TWO_PI * p117) * 0.16
                    + Math.sin(TWO_PI * p135) * 0.09
                    + Math.sin(TWO_PI * p176) * 0.08
                    + s2 * 0.07
                    + s4 * 0.07
                    + Math.sin(TWO_PI * p617) * (0.05 * hiEnv)) * decScale;

            double t = LabDSP.clamp(smoothedThrottle, 0.0, 1.0);
            double body = accSig * Math.sqrt(t) + decSig * Math.sqrt(1.0 - t);

            // Subtle steady-rate (1.0x) real-car texture bed so it retains cabin/motor grain with zero DJ drag
            double tex = 0.0;
            if (texPcm != null) {
                int idx = (int) texPos;
                int next = idx + 1 >= texPcm.length ? 0 : idx + 1;
                double rawTex = texPcm[idx] + (texPcm[next] - texPcm[idx]) * (texPos - idx);
                texPos += texStep;
                if (texPos >= texPcm.length) texPos -= texPcm.length;
                double hp = rawTex - texHpIn + TEX_HP_R * texHpOut;
                texHpIn = rawTex;
                texHpOut = hp;
                texLp += (hp - texLp) * TEX_LP_A;
                tex = texLp * (0.14 * LabDSP.clamp(motorRpm / 1600.0, 0.0, 1.0));
            }

            // Match LabDSP stem scaling (0.42) + author throttle curve
            double value = (body + tex) * authorGain * gain * 0.42;

            // Same 2-stage 2600 Hz Butterworth de-hiss filter as LabDSP.deHissElectric
            double y1 = LabDSP.EV_LP_B0 * value + lpZ1;
            lpZ1 = LabDSP.EV_LP_B1 * value - LabDSP.EV_LP_A1 * y1 + lpZ2;
            lpZ2 = LabDSP.EV_LP_B2 * value - LabDSP.EV_LP_A2 * y1;
            double y2 = LabDSP.EV_LP_B0 * y1 + lpZ3;
            lpZ3 = LabDSP.EV_LP_B1 * y1 - LabDSP.EV_LP_A1 * y2 + lpZ4;
            lpZ4 = LabDSP.EV_LP_B2 * y1 - LabDSP.EV_LP_A2 * y2;

            double mixed = out[i] + y2;
            if (Math.abs(mixed) > 0.85) {
                mixed = Math.copySign(Math.min(0.9799999, 0.85 + 0.13 * Math.tanh((Math.abs(mixed) - 0.85) / 0.13)), mixed);
            }
            out[i] = (float) mixed;
        }
    }

    private static float[] extractLoop(LabDSP.Voice v) {
        int len = v.end - v.start;
        if (len < 16) return null;
        if (v.pcm != null && v.start >= 0 && v.end <= v.pcm.length) {
            return Arrays.copyOfRange(v.pcm, v.start, v.end);
        }
        if (v.nativePcm != null) {
            FloatBuffer fb = v.nativePcm.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer();
            if (v.start >= 0 && v.end <= fb.capacity()) {
                float[] out = new float[len];
                fb.position(v.start);
                fb.get(out, 0, len);
                return out;
            }
        }
        return null;
    }

    private static double measureRms(float[] pcm) {
        double sum = 0.0;
        for (int i = 0; i < pcm.length; i++) sum += pcm[i] * pcm[i];
        return Math.sqrt(sum / Math.max(1, pcm.length));
    }

    private static double wrap(double p) {
        return p >= 1.0 ? p - (int) p : p;
    }
}
