package com.grandeur5w.activesound;

import android.os.Build;
import com.grandeur5w.systemcompat.FrameworkStateVerifier;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;
import org.json.JSONObject;

/** Exact observed build guard, checked before any service lookup. */
final class Profile {
    final JSONObject observation = new JSONObject();
    boolean matches;
    VehiclePlatforms.Platform platform;
    boolean candidate;

    Profile() {
        try {
            Map<String, String> facts = new LinkedHashMap<String, String>();
            Method get = Class.forName("android.os.SystemProperties").getMethod("get", String.class);
            for (String key : VehiclePlatforms.propertyNames()) {
                String actual = String.valueOf(get.invoke(null, key));
                observation.put(key, actual);
                facts.put(key, actual);
            }
            platform = VehiclePlatforms.resolve(facts, Build.VERSION.SDK_INT);
            matches = platform != null;
            candidate = VehiclePlatforms.family(facts, Build.VERSION.SDK_INT, Build.CPU_ABI);
            observation.put("connectionProfile", matches ? platform.id : "");
            observation.put("supportState", supportState(platform, candidate));
            observation.put("sdk", Build.VERSION.SDK_INT);
        } catch (Exception e) {
            platform = null;
            matches = false;
            candidate = false;
            try { observation.put("read_error", e.getClass().getSimpleName()); } catch (Exception ignored) { }
        }
    }

    static String supportState(VehiclePlatforms.Platform platform, boolean candidate) {
        if (platform != null) return "REFERENCE_PROFILE";
        return candidate ? "NEEDS_MAPPING" : "OUTSIDE_FIRST_RELEASE";
    }

    boolean rootVersionAllowed(String version) {
        return matches && platform.performanceAdapter == VehiclePerformance.KITKAT_CPU_V1
                && platform.rootVersions.contains(version);
    }

    private static final java.util.Map<String, FrameworkStateVerifier.Result> VERIFIED_FRAMEWORK_CACHE =
            new java.util.concurrent.ConcurrentHashMap<String, FrameworkStateVerifier.Result>();

    JSONObject verifyFramework() {
        JSONObject result = new JSONObject(), observed = new JSONObject(), diagnostics = new JSONObject();
        String cacheKey = (matches && platform != null && platform.framework != null) ? platform.id : null;
        FrameworkStateVerifier.Result verified = cacheKey == null ? null : VERIFIED_FRAMEWORK_CACHE.get(cacheKey);
        if (verified == null) {
            verified = FrameworkStateVerifier.verify(matches,
                    platform == null ? null : platform.framework);
            if (cacheKey != null && verified.ok) {
                VERIFIED_FRAMEWORK_CACHE.put(cacheKey, verified);
            }
        }
        try {
            for (Map.Entry<String, String> item : verified.observedSha256.entrySet()) {
                observed.put(item.getKey(), item.getValue());
            }
            for (Map.Entry<String, String> item : verified.diagnostics.entrySet()) {
                diagnostics.put(item.getKey(), item.getValue());
            }
            result.put("ok", verified.ok).put("observed_sha256", observed);
            result.put("framework_state", verified.state).put("diagnostics", diagnostics);
        } catch (Exception failure) {
            try { result.put("ok", false).put("read_error", failure.getClass().getSimpleName()); }
            catch (Exception ignored) { }
        }
        return result;
    }
}
