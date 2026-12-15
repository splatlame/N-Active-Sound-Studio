package com.grandeur5w.activesound;

import android.content.Context;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONException;
import org.json.JSONObject;

/** Owns the validated input session shared by the control, UI and audio readers. */
final class VehicleReader {
    private static final AtomicBoolean LEASE = new AtomicBoolean();
    final SignalState signals = new SignalState();
    final AtomicBoolean active = new AtomicBoolean(true);
    final SoundLog log;
    final Context context;
    final LiveModel motion;
    private final VehiclePlatforms.Platform platform;
    private volatile VehicleInputSource source;
    volatile String status = "차량 연결 준비";
    volatile boolean finished;

    VehicleReader(SoundLog logger, Context context, VehiclePlatforms.Platform platform) {
        this.log = logger;
        this.context = context;
        this.platform = platform;
        boolean hasGear = platform != null && !"unavailable".equals(platform.input.gearSource);
        motion = new LiveModel(hasGear ? platform.actualForwardGears : 0,
                platform == null ? 0 : platform.modeledForwardGears);
    }

    String gearLabel(long now) {
        LiveModel.Snapshot snap = motion(now);
        String gear = snap.gear;
        if (gear == null) return "Checking";
        if ("D".equals(gear)) {
            if (platform != null && platform.modeledForwardGears > 0 && !Ioniq5VirtualRpmModel.eShiftEnabled) {
                return "D";
            }
            return snap.soundGear >= 1 ? "D" + snap.soundGear : "D";
        }
        return gear;
    }

    LiveModel.Snapshot motion(long now) { return motion.snapshot(now); }

    boolean audioMotion(AudioMotionState.Reading target, long now) {
        return motion.audio.read(target, SignalClock.INSTANCE);
    }

    boolean start() {
        if (!LEASE.compareAndSet(false, true)) {
            status = "이전 수신 작업 정리 중";
            finished = true;
            return false;
        }
        Thread worker = new Thread(new Runnable() {
            public void run() { read(); }
        }, "vehicle-input");
        try {
            worker.start();
            return true;
        } catch (RuntimeException failure) {
            LEASE.set(false);
            finished = true;
            throw failure;
        }
    }

    /** Call on transport loss before reconnecting. Use the monotonic observation clock. */
    void inputGap(long boundaryNs) {
        signals.streamClosed(boundaryNs);
        motion.streamClosed(boundaryNs);
    }

    void close() {
        active.set(false);
        signals.close();
        motion.stop();
        VehicleInputSource current = source;
        if (current != null) current.close();
    }

    private void read() {
        try {
            Profile observed = new Profile();
            if (SimBuild.ENABLED && !observed.matches) {
                source = new SimVehicleInput(this);
                if (active.get()) source.read();
                return;
            }
            JSONObject verified = observed.verifyFramework();
            log.event("profile", observed.observation);
            log.event("framework_guard", verified);
            if (platform == null || observed.platform != platform || !observed.matches
                    || !verified.optBoolean("ok", false)) {
                throw new IllegalStateException("차량 연결 프로필·프레임워크 불일치");
            }
            if (!active.get()) return;
            source = platform.input.create(this, platform);
            if (source == null) throw new IllegalStateException("차량 입력 어댑터 없음");
            if (active.get()) source.read();
        } catch (Exception failure) {
            status = "수신 중지: " + failure.getClass().getSimpleName() + " / " + failure.getMessage();
            log.text("reader_error", status);
        } finally {
            try {
                close();
            } finally {
                finished = true;
                LEASE.set(false);
                log.text("reader_end", status);
            }
        }
    }

    JSONObject diagnostics(SignalState.Snapshot values) {
        VehicleInputSource current = source;
        JSONObject data = current == null ? new JSONObject() : current.diagnostics(values);
        if (platform != null) {
            try {
                data.put("vehicleInputAdapter", platform.input.id);
                data.put("rpmOrigin", platform.input.rpmSource);
                data.put("gearOrigin", platform.input.gearSource);
            } catch (JSONException ignored) { }
        }
        return data;
    }
}
