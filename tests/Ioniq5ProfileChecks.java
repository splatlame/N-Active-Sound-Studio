package com.grandeur5w.activesound;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.util.LinkedHashMap;
import java.util.Map;

/** Verifies Ioniq 5 profile resolution, 8-speed virtual gearbox, and real hscan_capture.bin replay. */
public final class Ioniq5ProfileChecks {
    public static void main(String[] args) throws Exception {
        checkProfileMatching();
        checkVirtualGearboxPull();
        checkWireAndGearLabel();
        if (args.length >= 1) {
            replayRealCapture(new File(args[0]));
        }
        System.out.println("IONIQ5_CHECKS_OK");
    }

    private static void checkProfileMatching() {
        Map<String, String> facts = new LinkedHashMap<String, String>(VehiclePlatforms.IONIQ5_NE_EV.properties);
        VehiclePlatforms.Platform resolved = VehiclePlatforms.resolve(facts, 19);
        assertTrue(resolved == VehiclePlatforms.IONIQ5_NE_EV, "Expected IONIQ5_NE_EV platform");
        assertTrue(resolved.powertrain == VehiclePlatforms.Powertrain.EV, "Expected EV powertrain");
        assertTrue(resolved.actualForwardGears == 0 && resolved.modeledForwardGears == 8, "Expected 0/8 gears");
        assertTrue(VehiclePlatforms.family(facts, 19, "armeabi-v7a"), "Expected Gen5W family match");

        // Changing part number must not match
        facts.put("sys.product.partnumber", "96560G8JA0");
        assertTrue(VehiclePlatforms.resolve(facts, 19) == null, "Mismatched part number must not resolve");
    }

    private static void checkVirtualGearboxPull() {
        Ioniq5VirtualRpmModel model = new Ioniq5VirtualRpmModel();
        long t = 1_000_000_000L;

        // 1. Stationary Park rev
        Ioniq5VirtualRpmModel.Result r = null;
        for (int i = 0; i < 40; i++) {
            t += 50_000_000L;
            r = model.update(0.0, 100.0, 0, Ioniq5VirtualRpmModel.MODE_SPORT, false, t);
        }
        assertTrue(r.gear == 0 && r.virtualRpm > 6500.0, "Park full-throttle rev failed: " + r.virtualRpm);

        // 2. Sport-mode 0 -> 150 km/h pull in D should upshift through multiple gears
        int maxGear = 0;
        double maxRpm = 0.0;
        for (int i = 0; i <= 150; i++) {
            t += 100_000_000L;
            r = model.update(i, 85.0, 5, Ioniq5VirtualRpmModel.MODE_SPORT, false, t);
            if (r.gear > maxGear) maxGear = r.gear;
            if (r.virtualRpm > maxRpm) maxRpm = r.virtualRpm;
        }
        assertTrue(maxGear >= 4 && maxGear <= 8, "Expected upshifts in Sport pull, maxGear=" + maxGear);
        assertTrue(maxRpm >= 6000.0 && maxRpm <= Ioniq5VirtualRpmModel.MAX_RPM, "Unexpected maxRpm=" + maxRpm);

        // 3. Hard braking back to 0 should downshift back to 1st
        for (int i = 150; i >= 0; i -= 5) {
            t += 100_000_000L;
            r = model.update(i, 0.0, 5, Ioniq5VirtualRpmModel.MODE_SPORT, true, t);
        }
        assertTrue(r.gear == 1, "Expected downshift to gear 1 at stop, got " + r.gear);

        // 4. Direct EV mode (eShiftEnabled = false) stays in gear 1 with smooth monotonic RPM
        Ioniq5VirtualRpmModel.eShiftEnabled = false;
        try {
            model.reset();
            double prevRpm = 0.0;
            for (int i = 0; i <= 150; i += 10) {
                t += 100_000_000L;
                r = model.update(i, 50.0, 5, Ioniq5VirtualRpmModel.MODE_NORMAL, false, t);
                assertTrue(r.gear == 1, "Direct EV must stay in gear 1, got " + r.gear);
                assertTrue(r.virtualRpm >= prevRpm - 1.0, "Direct EV RPM should rise smoothly");
                prevRpm = r.virtualRpm;
            }
            assertTrue(prevRpm > 4000.0, "Direct EV RPM should rise with speed, got " + prevRpm);
        } finally {
            Ioniq5VirtualRpmModel.eShiftEnabled = true;
        }

        // 5. Re-enabling e-Shift mid-drive at 100 km/h picks cruise gear (not 1st gear)
        t += 100_000_000L;
        r = model.update(100.0, 20.0, 5, Ioniq5VirtualRpmModel.MODE_NORMAL, false, t);
        assertTrue(r.gear >= 4 && r.gear <= 8, "Expected cruise gear on e-Shift re-enable at 100 km/h, got " + r.gear);
    }

    private static void checkWireAndGearLabel() {
        assertTrue(StudioWire.action("eShift"), "StudioWire must allow eShift action");
        assertTrue(java.util.Arrays.asList(StudioWire.STATE_KEYS).contains("eShift"),
                "StudioWire STATE_KEYS must include eShift");

        VehicleReader reader = new VehicleReader(null, null, VehiclePlatforms.IONIQ5_NE_EV);
        long now = 5_000_000_000L;
        reader.motion.stream(now);
        reader.motion.selector(5, now);
        reader.motion.modeledGear(4, now);
        Ioniq5VirtualRpmModel.eShiftEnabled = true;
        assertTrue("D4".equals(reader.gearLabel(now)), "Expected D4 in e-Shift, got " + reader.gearLabel(now));
        Ioniq5VirtualRpmModel.eShiftEnabled = false;
        try {
            assertTrue("D".equals(reader.gearLabel(now)), "Expected D in Direct EV, got " + reader.gearLabel(now));
        } finally {
            Ioniq5VirtualRpmModel.eShiftEnabled = true;
        }
    }

    private static void replayRealCapture(File file) throws Exception {
        VehicleReader reader = new VehicleReader(null, null, VehiclePlatforms.IONIQ5_NE_EV);
        final Ioniq5NeEvInput input = new Ioniq5NeEvInput(reader);
        HscanFrameDecoder decoder = HscanFrameDecoder.forCanFdBatches(new HscanFrameDecoder.BatchSink() {
            public void onBatch(int sender, int receiver, int type, int function, boolean fd,
                                boolean complete, int count, byte[] bytes, int offset, long arrivalNs) {
                input.onCanFdBatch(sender, receiver, type, function, fd, complete, count, bytes, offset, arrivalNs);
            }
        });

        double maxPedal = 0, maxRpm = 0, maxSpeed = 0, maxBrake = 0;
        boolean sawP = false, sawR = false, sawN = false, sawD = false, sawReady = false;
        long lastTs = 0;

        DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file)));
        try {
            byte[] magic = new byte[8];
            in.readFully(magic);
            in.readLong(); // startNs
            while (true) {
                long arrNs;
                int len;
                try {
                    arrNs = in.readLong();
                    len = in.readInt();
                } catch (EOFException eof) {
                    break;
                }
                byte[] chunk = new byte[len];
                in.readFully(chunk);
                lastTs = arrNs;
                assertTrue(decoder.feed(chunk, 0, len, arrNs), "Decoder overflow on real capture");
                SignalState.Snapshot s = reader.signals.snapshot(arrNs);
                LiveModel.Snapshot m = reader.motion(arrNs);
                if (s.ready) sawReady = true;
                if (!Double.isNaN(s.pedal) && s.pedal > maxPedal) maxPedal = s.pedal;
                if (!Double.isNaN(s.rpm) && s.rpm > maxRpm) maxRpm = s.rpm;
                if (m.speedKph != null && m.speedKph > maxSpeed) maxSpeed = m.speedKph;
                if (m.brakeBar != null && m.brakeBar > maxBrake) maxBrake = m.brakeBar;
                if ("P".equals(m.gear)) sawP = true;
                if ("R".equals(m.gear)) sawR = true;
                if ("N".equals(m.gear)) sawN = true;
                if ("D".equals(m.gear)) sawD = true;
            }
        } finally {
            in.close();
        }

        System.out.printf("REPLAY_SUMMARY ready=%s maxPedal=%.1f%% maxRpm=%.0f maxSpeed=%.2fkm/h maxBrake=%.1fbar gears=[P:%s R:%s N:%s D:%s]%n",
                sawReady, maxPedal, maxRpm, maxSpeed, maxBrake, sawP, sawR, sawN, sawD);
        assertTrue(sawReady, "Expected SignalState.ready during real capture");
        assertTrue(maxPedal > 99.0, "Expected ~100% pedal in capture, got " + maxPedal);
        assertTrue(maxRpm > 4000.0, "Expected stationary rev > 4000 RPM, got " + maxRpm);
        assertTrue(maxSpeed > 2.5 && maxSpeed < 4.0, "Expected ~2.9 km/h roll speed, got " + maxSpeed);
        assertTrue(maxBrake > 40.0, "Expected > 40 bar brake pressure, got " + maxBrake);
        assertTrue(sawP && sawR && sawN && sawD, "Expected all P/R/N/D gears observed");
        assertTrue(lastTs > 0, "Expected timestamps");
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }
}
