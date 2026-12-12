package com.grandeur5w.activesound;

import android.os.SystemClock;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;

/**
 * Read-only 2023 US Hyundai Ioniq 5 SEL (NE EV) Gen3 CAN-FD input adapter.
 * Verified on NEEV23.USA.0000.V015.012.260507 @hscan_mux stream:
 *   0x00e1: accelerator pedal (b5: 0..254), gear selector (b4: 0=P,5=D,6=N,7=R), drive mode ((b7>>2)&3)
 *   0x00e9: 4-wheel speed (4x16-bit LE * 0.03125 km/h)
 *   0x0060: cluster display speed fallback (b6: 1 km/h/LSB)
 *   0x0101: brake switch (b3 & 0x20) + hydraulic pressure (u16 b5..6 * 0.1 bar)
 */
final class Ioniq5NeEvInput extends VehicleInputSource {
    static final Factory FACTORY = new Factory("hscan-v015-ioniq5-ev", VehiclePlatforms.Powertrain.EV,
            "modeled", "modeled") {
        @Override VehicleInputSource create(VehicleReader reader, VehiclePlatforms.Platform platform) {
            return new Ioniq5NeEvInput(reader);
        }
    };

    static final int FN_VCU_DRIVE = 0x00e1;
    static final int FN_WHEEL_SPEED = 0x00e9;
    static final int FN_CLU_SPEED = 0x0060;
    static final int FN_IEB_BRAKE = 0x0101;

    private static final double PEDAL_SCALE = 100.0 / 254.0;
    private static final double WHEEL_SPEED_SCALE = 0.03125;

    private final VehicleReader reader;
    private final SoundLog log;
    private final AtomicBoolean active;
    private final SignalState signals;
    private final LiveModel motion;
    private final Ioniq5VirtualRpmModel virtualModel = new Ioniq5VirtualRpmModel();
    private final Object stateLock = new Object();

    private double latestSpeedKph = 0.0;
    private long latestSpeedAt = -1L;
    private long latestWheelSpeedAt = -1L;
    private double latestPedalPct = Double.NaN;
    private long latestPedalAt = -1L;
    private int latestSelector = -1;
    private volatile int latestDriveMode = Ioniq5VirtualRpmModel.MODE_NORMAL;
    private boolean latestBraking = false;
    private double latestBrakeBar = 0.0;
    private double latestVirtualRpm = Ioniq5VirtualRpmModel.IDLE_RPM;
    private int latestGear = 0;

    private volatile SocketCapture socket;
    private volatile long canBatches;

    Ioniq5NeEvInput(VehicleReader reader) {
        this.reader = reader;
        this.active = reader.active;
        this.signals = reader.signals;
        this.motion = reader.motion;
        this.log = reader.log;
    }

    private static void inputPriority() {
        try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY); }
        catch (RuntimeException denied) { }
    }

    @Override void close() {
        SocketCapture capture = socket;
        if (capture != null) capture.close("sound_session_stopped");
    }

    /** Pure CAN-FD batch handler (unit-testable on host JVM with real vehicle captures). */
    void onCanFdBatch(int sender, int receiver, int type, int function, boolean fd,
                      boolean complete, int count, byte[] bytes, int offset, long at) {
        if (!active.get() || sender != 0x0b || receiver != 0x8e || type != 1
                || function != 0x8bc7 || !fd || !complete) return;

        motion.stream(at);
        canBatches++;
        int p = offset + 3;
        boolean updatedDrive = false;

        synchronized (stateLock) {
            for (int n = 0; n < count; n++) {
                int fn = ((bytes[p] & 255) << 8) | (bytes[p + 1] & 255);
                p += 2;
                int length = bytes[p++] & 255;
                if (length == 8) {
                    if (fn == FN_VCU_DRIVE) {
                        int sel = bytes[p + 4] & 0x0f;
                        if (sel == 0 || sel == 5 || sel == 6 || sel == 7 || sel == 12) {
                            latestSelector = sel;
                            motion.selector(sel, at);
                            updatedDrive = true;
                        }
                        int rawPedal = bytes[p + 5] & 255;
                        if (rawPedal != 255) {
                            latestPedalPct = Math.min(100.0, rawPedal * PEDAL_SCALE);
                            latestPedalAt = at;
                            updatedDrive = true;
                        }
                        int mode = (bytes[p + 7] >>> 2) & 0x03;
                        if (mode <= 2) {
                            latestDriveMode = mode;
                        }
                    } else if (fn == FN_WHEEL_SPEED) {
                        int fl = (bytes[p] & 255) | ((bytes[p + 1] & 255) << 8);
                        int fr = (bytes[p + 2] & 255) | ((bytes[p + 3] & 255) << 8);
                        int rl = (bytes[p + 4] & 255) | ((bytes[p + 5] & 255) << 8);
                        int rr = (bytes[p + 6] & 255) | ((bytes[p + 7] & 255) << 8);
                        if (fl != 0xffff && fr != 0xffff && rl != 0xffff && rr != 0xffff) {
                            double avg = (fl + fr + rl + rr) * 0.25 * WHEEL_SPEED_SCALE;
                            if (avg >= 0.0 && avg <= 300.0) {
                                latestSpeedKph = avg;
                                latestSpeedAt = at;
                                latestWheelSpeedAt = at;
                                motion.speedKph(avg, at);
                                updatedDrive = true;
                            }
                        }
                    } else if (fn == FN_CLU_SPEED) {
                        boolean wheelFresh = latestWheelSpeedAt >= 0L && at >= latestWheelSpeedAt
                                && at - latestWheelSpeedAt <= SignalState.MAX_AGE_NS;
                        if (!wheelFresh) {
                            int rawKph = bytes[p + 6] & 255;
                            if (rawKph != 255) {
                                latestSpeedKph = rawKph;
                                latestSpeedAt = at;
                                motion.speedKph(latestSpeedKph, at);
                                updatedDrive = true;
                            }
                        }
                    } else if (fn == FN_IEB_BRAKE) {
                        latestBraking = (bytes[p + 3] & 0x20) != 0;
                        int rawPress = (bytes[p + 5] & 255) | ((bytes[p + 6] & 255) << 8);
                        if (rawPress != 0xffff && rawPress <= 3000) {
                            latestBrakeBar = rawPress * 0.1;
                            motion.brakeBar(latestBrakeBar, at);
                        }
                    }
                }
                p += length;
            }
            if (updatedDrive) {
                publishVirtualDriveLocked(at);
            }
        }
    }

    private void publishVirtualDriveLocked(long at) {
        if (latestPedalAt < 0L || Double.isNaN(latestPedalPct)) return;
        boolean speedFresh = latestSpeedAt >= 0L && at >= latestSpeedAt
                && at - latestSpeedAt <= SignalState.MAX_AGE_NS;
        double spd = speedFresh ? latestSpeedKph : 0.0;

        Ioniq5VirtualRpmModel.Result res = virtualModel.update(
                spd, latestPedalPct, latestSelector, latestDriveMode, latestBraking, at);
        latestVirtualRpm = res.virtualRpm;
        latestGear = res.gear;

        long rpmTime = speedFresh ? Math.min(latestSpeedAt, at) : at;
        signals.observeDrive(res.virtualRpm, rpmTime, latestPedalPct, latestPedalAt, at);
        motion.rpm(Double.valueOf(res.virtualRpm), at);
        if (res.gear >= 1 && res.gear <= Ioniq5NeEvV015.MODELED_FORWARD_GEARS) {
            motion.modeledGear(res.gear, at);
        }
    }

    @Override void read() throws Exception {
        inputPriority();
        HscanFrameDecoder decoder = HscanFrameDecoder.forCanFdBatches(new HscanFrameDecoder.BatchSink() {
            public void onBatch(int sender, int receiver, int type, int function, boolean fd,
                                boolean complete, int count, byte[] bytes, int offset, long at) {
                onCanFdBatch(sender, receiver, type, function, fd, complete, count, bytes, offset, at);
            }
        });
        try {
            if (!active.get()) return;
            SocketCapture capture = SocketCapture.borrowed(active);
            socket = capture;
            if (!capture.start()) throw new IllegalStateException("Ioniq 5 HSCAN input socket unavailable");
            reader.status = "Waiting for Ioniq 5 CAN-FD";

            while (active.get() && !capture.stopped()) {
                SocketCapture.Chunk chunk;
                int drained = 0;
                while (active.get() && drained++ < SocketCapture.QUEUE_CAPACITY && (chunk = capture.poll()) != null) {
                    try {
                        if (!decoder.feed(chunk.bytes, 0, chunk.length, chunk.arrivalNs)) {
                            throw new IllegalStateException("Ioniq 5 CAN-FD parse overflow");
                        }
                    } finally {
                        capture.release(chunk);
                    }
                }
                boolean ready = signals.audioReady(SignalClock.INSTANCE);
                reader.status = ready ? ("Ioniq 5 EV · " + (Ioniq5VirtualRpmModel.eShiftEnabled ? "8-spd " : "Direct EV ") + modeName(latestDriveMode))
                        : "Waiting for Ioniq 5 signals";
                Thread.sleep(5);
            }
        } finally {
            active.set(false);
            signals.close();
            motion.stop();
            virtualModel.reset();
            SocketCapture s = socket;
            if (s != null) {
                s.close("reader_end");
                s.awaitClosed();
                s.discardPending();
                if (log != null) log.event("socket_end", s.stats());
            }
            decoder.gap();
        }
    }

    private static String modeName(int mode) {
        if (mode == Ioniq5VirtualRpmModel.MODE_ECO) return "Eco";
        if (mode == Ioniq5VirtualRpmModel.MODE_SPORT) return "Sport";
        return "Normal";
    }

    @Override JSONObject diagnostics(SignalState.Snapshot values) {
        JSONObject data = new JSONObject();
        try {
            data.put("sound_rpm_source", "ioniq5_8speed_virtual_rpm");
            data.put("can_fd_batches", canBatches);
            data.put("virtual_rpm", finiteOrNull(latestVirtualRpm));
            data.put("speed_kph", finiteOrNull(latestSpeedKph));
            data.put("modeled_gear", latestGear);
            data.put("selector", latestSelector);
            data.put("drive_mode", modeName(latestDriveMode));
            data.put("braking", latestBraking);
            data.put("brake_bar", finiteOrNull(latestBrakeBar));
            data.put("pedal_percent", finiteOrNull(values.pedal));
            data.put("inputs_valid", values.inputsValid);
            data.put("ready", values.ready);
        } catch (Exception ignored) { }
        return data;
    }

    private static Object finiteOrNull(double value) {
        return Double.isNaN(value) || Double.isInfinite(value) ? JSONObject.NULL : Double.valueOf(value);
    }
}
