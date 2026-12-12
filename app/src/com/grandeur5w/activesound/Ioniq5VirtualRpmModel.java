package com.grandeur5w.activesound;

/**
 * Pure 8-speed Ioniq 5 N e-Shift style virtual gearbox & RPM model for EVs.
 * Drives continuous RPM and modeled gears (1..8) from wheel speed, accelerator pedal,
 * gear selector (P/R/N/D), brake pressure, and Eco/Normal/Sport drive mode.
 */
public final class Ioniq5VirtualRpmModel {
    public static final int MODE_ECO = 0;
    public static final int MODE_NORMAL = 1;
    public static final int MODE_SPORT = 2;

    // 8-speed N wet DCT inspired ratios + 235/55R19 Ioniq 5 SEL tire circumference
    public static final double[] GEAR_RATIOS = {3.714, 2.261, 1.540, 1.158, 0.909, 0.750, 0.635, 0.545};
    public static final double FINAL_DRIVE = 3.85;
    public static final double REVERSE_RATIO = 3.40;
    public static final double TIRE_CIRCUMFERENCE_M = 2.285;

    public static final double IDLE_RPM = 780.0;
    public static final double REDLINE_RPM = 7200.0;
    public static final double MAX_RPM = 7400.0;
    /** Toggleable from UI: true = 8-speed N e-Shift, false = single-speed continuous EV pitch. */
    public static volatile boolean eShiftEnabled = true;

    private static final long MIN_UPSHIFT_DWELL_NS = 280000000L;
    private static final long MIN_DOWNSHIFT_DWELL_NS = 240000000L;
    private static final long SHIFT_BLEND_NS = 130000000L;

    public static final class Result {
        public final double virtualRpm;
        public final int gear; // 1..8 in D, -1 in R, 0 in P/N

        Result(double virtualRpm, int gear) {
            this.virtualRpm = virtualRpm;
            this.gear = gear;
        }
    }

    private int currentGear = 1;
    private double smoothedRpm = IDLE_RPM;
    private long lastUpdateNs = -1L;
    private long lastShiftNs = -1L;
    private int lastSelector = -1;

    public void reset() {
        currentGear = 1;
        smoothedRpm = IDLE_RPM;
        lastUpdateNs = -1L;
        lastShiftNs = -1L;
        lastSelector = -1;
    }

    public static double rpmForSpeedAndGear(double speedKmh, int gear) {
        if (speedKmh <= 0.0 || gear < 1 || gear > GEAR_RATIOS.length) return IDLE_RPM;
        double wheelRpm = (speedKmh * 1000.0 / 60.0) / TIRE_CIRCUMFERENCE_M;
        return wheelRpm * GEAR_RATIOS[gear - 1] * FINAL_DRIVE;
    }

    public Result update(double speedKmh, double pedalPct, int selector,
                         int driveMode, boolean braking, long nowNs) {
        double speed = Double.isNaN(speedKmh) || speedKmh < 0.0 ? 0.0 : speedKmh;
        double throttle = clamp(Double.isNaN(pedalPct) ? 0.0 : pedalPct / 100.0, 0.0, 1.0);
        double dt = lastUpdateNs >= 0L && nowNs > lastUpdateNs
                ? Math.min(0.25, (nowNs - lastUpdateNs) / 1e9) : 0.02;
        lastUpdateNs = nowNs;

        // Park (0) or Neutral (6) or unknown: allow live stationary revving!
        if (selector == 0 || selector == 6 || selector < 0) {
            lastSelector = selector;
            double target = IDLE_RPM + throttle * (REDLINE_RPM - IDLE_RPM);
            double rate = target > smoothedRpm ? 5200.0 : 3400.0;
            smoothedRpm = approach(smoothedRpm, target, rate * dt);
            smoothedRpm = clamp(smoothedRpm, IDLE_RPM, REDLINE_RPM);
            return new Result(smoothedRpm, 0);
        }

        // Reverse (7)
        if (selector == 7) {
            lastSelector = selector;
            double wheelRpm = (speed * 1000.0 / 60.0) / TIRE_CIRCUMFERENCE_M;
            double coupled = wheelRpm * REVERSE_RATIO * FINAL_DRIVE;
            double slipFloor = IDLE_RPM + throttle * 1450.0;
            double target = clamp(Math.max(coupled, slipFloor), IDLE_RPM, 4800.0);
            smoothedRpm = approach(smoothedRpm, target, 4500.0 * dt);
            return new Result(smoothedRpm, -1);
        }

        // Forward Drive (5 / 12)
        if (!eShiftEnabled) {
            lastSelector = -1; // Force initialGearForSpeed when re-enabling e-Shift at speed
            currentGear = 1;
            double speedNorm = clamp(speed / 185.0, 0.0, 1.0);
            double speedRpm = IDLE_RPM + speedNorm * (REDLINE_RPM - IDLE_RPM);
            double loadBoost = throttle * (driveMode == MODE_SPORT ? 950.0 : 600.0) * (1.0 - 0.5 * speedNorm);
            double targetRpm = clamp(speedRpm + loadBoost, IDLE_RPM, REDLINE_RPM);
            smoothedRpm = approach(smoothedRpm, targetRpm, (targetRpm > smoothedRpm ? 6200.0 : 4600.0) * dt);
            return new Result(smoothedRpm, 1);
        }

        if (lastSelector != 5 && lastSelector != 12) {
            currentGear = initialGearForSpeed(speed, driveMode);
            lastShiftNs = nowNs;
        }
        lastSelector = selector;

        currentGear = selectGear(speed, throttle, driveMode, braking, nowNs);

        double coupledRpm = rpmForSpeedAndGear(speed, currentGear);
        // Smooth launch / low-speed clutch slip blend (0..14 km/h) so takeoffs feel crisp
        double slipWeight = clamp(1.0 - (speed / 14.0), 0.0, 1.0);
        double launchRpm = IDLE_RPM + throttle * (driveMode == MODE_SPORT ? 2100.0 : 1550.0);
        double targetRpm = Math.max(coupledRpm, launchRpm * slipWeight + IDLE_RPM * (1.0 - slipWeight));
        targetRpm = clamp(targetRpm, IDLE_RPM, MAX_RPM);

        boolean shifting = lastShiftNs >= 0L && (nowNs - lastShiftNs) < SHIFT_BLEND_NS;
        double rate = shifting ? 11000.0 : (targetRpm > smoothedRpm ? 6800.0 : 4800.0);
        smoothedRpm = approach(smoothedRpm, targetRpm, rate * dt);
        smoothedRpm = clamp(smoothedRpm, IDLE_RPM, MAX_RPM);
        return new Result(smoothedRpm, currentGear);
    }

    private int selectGear(double speedKmh, double throttle, int driveMode, boolean braking, long nowNs) {
        if (speedKmh < 3.0) {
            if (currentGear != 1) {
                currentGear = 1;
                lastShiftNs = nowNs;
            }
            return 1;
        }

        double upshiftRpm;
        double downshiftRpm;
        if (driveMode == MODE_SPORT) {
            upshiftRpm = 3400.0 + throttle * 3550.0;   // 3400..6950 RPM
            downshiftRpm = 2150.0 + throttle * 1750.0 + (braking ? 550.0 : 0.0);
        } else if (driveMode == MODE_ECO) {
            upshiftRpm = 2200.0 + throttle * 2700.0;   // 2200..4900 RPM
            downshiftRpm = 1350.0 + throttle * 1050.0;
        } else {
            upshiftRpm = 2650.0 + throttle * 3750.0;   // 2650..6400 RPM
            downshiftRpm = 1650.0 + throttle * 1350.0 + (braking ? 300.0 : 0.0);
        }

        double curRpm = rpmForSpeedAndGear(speedKmh, currentGear);
        long dwellNs = lastShiftNs < 0L ? Long.MAX_VALUE : (nowNs - lastShiftNs);

        if (currentGear < GEAR_RATIOS.length && curRpm >= upshiftRpm
                && (dwellNs >= MIN_UPSHIFT_DWELL_NS || curRpm >= REDLINE_RPM - 150.0)) {
            int next = currentGear;
            while (next < GEAR_RATIOS.length && rpmForSpeedAndGear(speedKmh, next) >= upshiftRpm) {
                next++;
                if (curRpm < REDLINE_RPM - 250.0) break;
            }
            if (next != currentGear) {
                currentGear = next;
                lastShiftNs = nowNs;
            }
        } else if (currentGear > 1 && curRpm <= downshiftRpm
                && (dwellNs >= MIN_DOWNSHIFT_DWELL_NS || throttle >= 0.78)) {
            int next = currentGear;
            while (next > 1 && rpmForSpeedAndGear(speedKmh, next) <= downshiftRpm
                    && rpmForSpeedAndGear(speedKmh, next - 1) <= REDLINE_RPM - 500.0) {
                next--;
                if (throttle < 0.78) break;
            }
            if (next != currentGear) {
                currentGear = next;
                lastShiftNs = nowNs;
            }
        }
        return currentGear;
    }

    private static int initialGearForSpeed(double speedKmh, int driveMode) {
        double targetMinRpm = driveMode == MODE_SPORT ? 2500.0 : (driveMode == MODE_ECO ? 1500.0 : 1850.0);
        for (int g = GEAR_RATIOS.length; g >= 1; g--) {
            if (rpmForSpeedAndGear(speedKmh, g) >= targetMinRpm) return g;
        }
        return 1;
    }

    private static double approach(double cur, double target, double maxDelta) {
        if (cur < target) return Math.min(target, cur + maxDelta);
        return Math.max(target, cur - maxDelta);
    }

    private static double clamp(double value, double lo, double hi) {
        return value < lo ? lo : (value > hi ? hi : value);
    }
}
