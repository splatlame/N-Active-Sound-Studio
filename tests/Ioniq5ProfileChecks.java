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
        checkElectricMotionGain();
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

    private static void checkElectricMotionGain() {
        LabDSP.Bank ev = new LabDSP.Bank();
        ev.electric = true;
        LabDSP.Bank ice = new LabDSP.Bank();
        ice.electric = false;

        // Stopped at 0 km/h with idle RPM -> silent (no EV hiss)
        assertTrue(LabMixer.electricMotionGain(ev, false, true, 0.0, Ioniq5VirtualRpmModel.IDLE_RPM) == 0.0,
                "EV bank should be silent at 0 km/h idle");
        // ICE bank stays audible at 0 km/h idle
        assertTrue(LabMixer.electricMotionGain(ice, false, true, 0.0, Ioniq5VirtualRpmModel.IDLE_RPM) == 1.0,
                "ICE bank should remain audible at 0 km/h idle");

        // Stationary rev in Park then releasing pedal must wind down smoothly with RPM instead of cutting immediately
        Ioniq5VirtualRpmModel model = new Ioniq5VirtualRpmModel();
        long t = 1_000_000_000L;
        Ioniq5VirtualRpmModel.Result r = null;
        for (int i = 0; i < 20; i++) {
            t += 50_000_000L;
            r = model.update(0.0, 70.0, 0, Ioniq5VirtualRpmModel.MODE_NORMAL, false, t);
        }
        assertTrue(r.virtualRpm > 4000.0, "Expected stationary rev > 4000 RPM, got " + r.virtualRpm);

        // Immediately on pedal release (t=0, speed=0), gain must stay 1.0 while RPM is still winding down
        t += 20_000_000L;
        r = model.update(0.0, 0.0, 0, Ioniq5VirtualRpmModel.MODE_NORMAL, false, t);
        double gainAfterRelease = LabMixer.electricMotionGain(ev, false, true, 0.0, r.virtualRpm);
        assertTrue(gainAfterRelease == 1.0,
                "EV gain must not cut immediately on pedal release (rpm=" + r.virtualRpm + ", gain=" + gainAfterRelease + ")");

        // Walk through wind-down: must pass through intermediate fade values and reach 0.0 at idle
        boolean sawMidFade = false;
        double prevGain = gainAfterRelease;
        for (int i = 0; i < 120; i++) {
            t += 20_000_000L;
            r = model.update(0.0, 0.0, 0, Ioniq5VirtualRpmModel.MODE_NORMAL, false, t);
            double g = LabMixer.electricMotionGain(ev, false, true, 0.0, r.virtualRpm);
            assertTrue(g <= prevGain + 1e-9, "EV wind-down gain must be monotonically non-increasing");
            if (g > 0.05 && g < 0.95) sawMidFade = true;
            prevGain = g;
        }
        assertTrue(sawMidFade, "Expected gradual fade during EV RPM wind-down");
        assertTrue(prevGain == 0.0, "Expected EV gain to settle at 0.0 at idle, got " + prevGain);

        // Coasting down to a stop fades gently into silence without an abrupt low-speed cut
        double slowGain = LabMixer.electricMotionGain(ev, false, true, 9.0, Ioniq5VirtualRpmModel.IDLE_RPM);
        double creepGain = LabMixer.electricMotionGain(ev, false, true, 3.0, Ioniq5VirtualRpmModel.IDLE_RPM);
        assertTrue(slowGain > creepGain && creepGain > 0.0 && slowGain < 0.35,
                "Expected gentle low-speed roll fade, slow=" + slowGain + ", creep=" + creepGain);
        assertTrue(LabMixer.electricMotionGain(ev, false, true, 30.0, 2500.0) == 1.0,
                "Expected full gain while driving at 30 km/h");

        // Ioniq 5 N Exh bank is muted (inharmonic beating/clicking >4000 RPM); Eng bank ramps smoothly 1500..2250 RPM
        LabDSP.Bank ioniqExh = new LabDSP.Bank();
        ioniqExh.electric = true;
        ioniqExh.id = "restored__E_E0NM_European_Sport_1_Exh";
        assertTrue(LabMixer.electricMotionGain(ioniqExh, false, true, 120.0, 5500.0) == 0.0,
                "Ioniq 5 N Exh bank must be muted while driving");
        assertTrue(LabMixer.electricMotionGain(ioniqExh, false, false, null, 5500.0) == 0.0,
                "Ioniq 5 N Exh bank must be muted in REV mode");
        LabDSP.Bank ioniqEng = new LabDSP.Bank();
        ioniqEng.electric = true;
        ioniqEng.id = "restored__E_E0NM_European_Sport_1_Eng";
        assertTrue(LabMixer.electricMotionGain(ioniqEng, false, true, 14.0, 1500.0) == 0.0,
                "Ioniq 5 N Eng bank should start handoff at 1500 RPM");
        assertTrue(LabMixer.electricMotionGain(ioniqEng, false, true, 45.0, 2250.0) == 1.0,
                "Ioniq 5 N Eng bank should be full gain by 2250 RPM");

        // EV de-hiss filter preserves 300 Hz motor tone and strips 8 kHz white-noise band
        LabDSP dspLow = new LabDSP();
        float[] lowTone = new float[1024];
        for (int i = 0; i < lowTone.length; i++) lowTone[i] = (float) Math.sin(2.0 * Math.PI * 300.0 * i / LabDSP.RATE);
        dspLow.deHissElectric(lowTone, lowTone.length);
        double lowRms = 0;
        for (int i = 256; i < lowTone.length; i++) lowRms += lowTone[i] * lowTone[i];
        lowRms = Math.sqrt(lowRms / (lowTone.length - 256));
        assertTrue(lowRms > 0.68, "EV de-hiss filter must preserve 300 Hz motor tone, rms=" + lowRms);

        LabDSP dspHi = new LabDSP();
        float[] hiHiss = new float[1024];
        for (int i = 0; i < hiHiss.length; i++) hiHiss[i] = (float) Math.sin(2.0 * Math.PI * 8000.0 * i / LabDSP.RATE);
        dspHi.deHissElectric(hiHiss, hiHiss.length);
        double hiRms = 0;
        for (int i = 256; i < hiHiss.length; i++) hiRms += hiHiss[i] * hiHiss[i];
        hiRms = Math.sqrt(hiRms / (hiHiss.length - 256));
        assertTrue(hiRms < 0.05, "EV de-hiss filter must suppress 8 kHz hiss, rms=" + hiRms);

        // Evolution synth: silent at 0 gain, smooth bounded tone under load, and whitelisted on StudioWire
        assertTrue(StudioWire.action("evolution"), "StudioWire must allow evolution action");
        assertTrue(java.util.Arrays.asList(StudioWire.STATE_KEYS).contains("evolution"),
                "StudioWire STATE_KEYS must include evolution");
        EvolutionSynth evo = new EvolutionSynth();
        evo.state(3500.0, 0.7, 2, true);
        float[] evoBuf = new float[4096];
        evo.render(evoBuf, evoBuf.length, 3500.0, 0.7, 0.55, true);
        double evoRms = 0, evoPeak = 0;
        for (int i = 2048; i < evoBuf.length; i++) {
            evoRms += evoBuf[i] * evoBuf[i];
            evoPeak = Math.max(evoPeak, Math.abs(evoBuf[i]));
        }
        evoRms = Math.sqrt(evoRms / (evoBuf.length - 2048));
        assertTrue(evoRms > 0.003 && evoPeak < 0.03, "EvolutionSynth produced unexpected level rms=" + evoRms + " peak=" + evoPeak);
        evo.reset();
        evo.render(evoBuf, 256, Ioniq5VirtualRpmModel.IDLE_RPM, 0.0, 0.0, true);
        assertTrue(evoBuf[255] == 0.0f, "EvolutionSynth must be silent at 0 gain");

        // EvCoastWhine: resamples the attached car's own PCM below LabDSP's 0.65x floor, silent at stop & above handoff
        LabDSP.Bank coastBank = new LabDSP.Bank();
        coastBank.electric = true;
        LabDSP.Voice accV = new LabDSP.Voice();
        accV.role = "acc";
        accV.rpm = 2919.0;
        accV.rate = LabDSP.RATE;
        accV.pcm = new float[2048];
        for (int i = 0; i < accV.pcm.length; i++) {
            accV.pcm[i] = (float) (0.25 * Math.sin(2.0 * Math.PI * 300.0 * i / LabDSP.RATE));
        }
        accV.start = 0;
        accV.end = accV.pcm.length;
        LabDSP.Voice decV = new LabDSP.Voice();
        decV.role = "dec";
        decV.rpm = 3087.0;
        decV.rate = LabDSP.RATE;
        decV.pcm = accV.pcm.clone();
        decV.start = 0;
        decV.end = decV.pcm.length;
        coastBank.voices = new LabDSP.Voice[]{accV, decV};

        EvCoastWhine coast = new EvCoastWhine();
        coast.attach(coastBank);
        assertTrue(coast.hasSamples(), "EvCoastWhine must attach car bank samples");
        float[] coastBuf = new float[2048];
        // Stopped at 0 km/h idle -> silent
        coast.renderAdd(coastBuf, coastBuf.length, Ioniq5VirtualRpmModel.IDLE_RPM, 0.0, 0.0, 0.5, 0.0, true);
        assertTrue(coastBuf[coastBuf.length - 1] == 0.0f, "EvCoastWhine must be silent at 0 km/h idle");
        // Coasting at 10 km/h (~1042 RPM, well below LabDSP's 0.65x floor) -> audible real-sample pitch-down
        coast.renderAdd(coastBuf, coastBuf.length, 1042.0, 10.0, 0.0, 0.5, 0.0, true);
        double coastRms = 0;
        for (int i = 1024; i < coastBuf.length; i++) coastRms += coastBuf[i] * coastBuf[i];
        coastRms = Math.sqrt(coastRms / 1024.0);
        assertTrue(coastRms > 0.005 && coastRms < 0.2, "EvCoastWhine low-speed coast level unexpected: " + coastRms);
        // Reset preserves attached samples and silences state; full handoff (sampleFade=1) adds nothing
        coast.reset();
        assertTrue(coast.hasSamples(), "EvCoastWhine.reset() must preserve attached car samples");
        java.util.Arrays.fill(coastBuf, 0f);
        coast.renderAdd(coastBuf, coastBuf.length, 4000.0, 45.0, 0.3, 0.5, 1.0, true);
        assertTrue(coastBuf[coastBuf.length - 1] == 0.0f, "EvCoastWhine must contribute 0 at full bank handoff");
    }

    private static void checkWireAndGearLabel() {
        assertTrue(StudioWire.action("eShift"), "StudioWire must allow eShift action");
        assertTrue(java.util.Arrays.asList(StudioWire.STATE_KEYS).contains("eShift"),
                "StudioWire STATE_KEYS must include eShift");
        assertTrue(StudioWire.action("autoStart"), "StudioWire must allow autoStart action");
        assertTrue(java.util.Arrays.asList(StudioWire.STATE_KEYS).contains("autoStart"),
                "StudioWire STATE_KEYS must include autoStart");
        assertTrue(PortController.lightAction("autoStart"), "PortController.lightAction must include autoStart");
        assertTrue(StudioWakeReceiver.isAutoStartWake("android.intent.action.BOOT_COMPLETED"),
                "BOOT_COMPLETED must trigger auto-start wake");
        assertTrue(StudioWakeReceiver.isAutoStartWake("com.hkmc.intent.action.SYSTEM_POWERON"),
                "SYSTEM_POWERON must trigger auto-start wake");
        assertTrue(StudioWakeReceiver.isAutoStartWake(StudioWakeReceiver.ACTION_ACC_STATUS_CHANGED),
                "ACTION_ACC_STATUS_CHANGED must trigger auto-start wake");
        assertTrue(StudioWakeReceiver.isWake("com.mobis.intent.action.SCREEN_ON")
                && !StudioWakeReceiver.isAutoStartWake("com.mobis.intent.action.SCREEN_ON"),
                "SCREEN_ON should prepare without overriding manual power-off");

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
