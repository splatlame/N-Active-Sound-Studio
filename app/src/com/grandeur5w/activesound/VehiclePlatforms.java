package com.grandeur5w.activesound;

import com.grandeur5w.systemcompat.FrameworkStateVerifier;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Installation profiles for physical head units; sound catalog vehicles are selected separately. */
final class VehiclePlatforms {
    enum Powertrain { ICE, EV, HEV }

    private static final List<String> IDENTITY_KEYS = Arrays.asList(
            "ro.build.fingerprint", "ro.product.name", "ro.build.version.incremental",
            "ro.build.version.release", "ro.hardware", "ro.build.product", "sys.product.partnumber");

    static final class Platform {
        final String id;
        final String label;
        final Powertrain powertrain;
        final int sdk;
        final Map<String, String> properties;
        final FrameworkStateVerifier.Manifest framework;
        final VehicleInputSource.Factory input;
        final int actualForwardGears;
        final int modeledForwardGears;
        final VehicleAudioOutput audioAdapter;
        final VehiclePerformance performanceAdapter;
        final Set<String> rootVersions;

        Platform(String id, String label, Powertrain powertrain, int sdk, Map<String, String> properties,
                 FrameworkStateVerifier.Manifest framework, VehicleInputSource.Factory input,
                 int actualForwardGears, int modeledForwardGears, VehicleAudioOutput audioAdapter,
                 VehiclePerformance performanceAdapter, Set<String> rootVersions) {
            if (blank(id) || blank(label) || sdk <= 0 || powertrain == null || framework == null
                    || input == null || input.powertrain != powertrain
                    || actualForwardGears < 0 || actualForwardGears > 8
                    || modeledForwardGears < 0 || modeledForwardGears > 8
                    || audioAdapter == null || performanceAdapter == null || rootVersions == null) {
                throw new IllegalArgumentException("Incomplete vehicle profile or incompatible input adapter");
            }
            if ("modeled".equals(input.gearSource) != (modeledForwardGears > 0)
                    || ("measured".equals(input.gearSource) && actualForwardGears == 0)) {
                throw new IllegalArgumentException("Gear counts do not match the input source");
            }
            if (properties == null || !properties.keySet().containsAll(IDENTITY_KEYS)) {
                throw new IllegalArgumentException("Incomplete head unit identity");
            }
            for (Map.Entry<String, String> entry : properties.entrySet()) {
                if (blank(entry.getKey()) || blank(entry.getValue())) {
                    throw new IllegalArgumentException("Empty head unit property");
                }
            }
            for (String version : rootVersions) {
                if (blank(version)) throw new IllegalArgumentException("Empty performance provider version");
            }
            this.id = id;
            this.label = label;
            this.powertrain = powertrain;
            this.sdk = sdk;
            this.properties = Collections.unmodifiableMap(new LinkedHashMap<String, String>(properties));
            this.framework = framework;
            this.input = input;
            this.actualForwardGears = actualForwardGears;
            this.modeledForwardGears = modeledForwardGears;
            this.audioAdapter = audioAdapter;
            this.performanceAdapter = performanceAdapter;
            this.rootVersions = Collections.unmodifiableSet(new LinkedHashSet<String>(rootVersions));
        }

        boolean matches(Map<String, String> facts, int observedSdk) {
            if (sdk != observedSdk || facts == null) return false;
            for (Map.Entry<String, String> expected : properties.entrySet()) {
                if (!expected.getValue().equals(facts.get(expected.getKey()))) return false;
            }
            return true;
        }
    }

    static final Platform IGPE = GrandeurIgpeV039.create();
    static final Platform IONIQ5_NE_EV = Ioniq5NeEvV015.create();
    static final List<Platform> APPROVED = approvedPlatforms();

    private static List<Platform> approvedPlatforms() {
        java.util.ArrayList<Platform> list = new java.util.ArrayList<Platform>();
        list.add(IGPE);
        list.add(IONIQ5_NE_EV);
        list.addAll(CustomVehicleProfiles.all());
        return Collections.unmodifiableList(list);
    }

    static Platform resolve(Map<String, String> facts, int sdk) {
        return resolve(APPROVED, facts, sdk);
    }

    static Platform resolve(Iterable<Platform> registered, Map<String, String> facts, int sdk) {
        Platform found = null;
        for (Platform platform : registered) {
            if (platform.matches(facts, sdk)) {
                if (found != null) return null;
                found = platform;
            }
        }
        return found;
    }

    static boolean family(Map<String, String> facts, int sdk, String abi) {
        String name = facts.get("ro.product.name");
        String hardware = facts.get("ro.hardware");
        return sdk == 19 && abi != null && abi.startsWith("armeabi") && name != null
                && name.startsWith("wp_daudioplus_") && hardware != null
                && (hardware.startsWith("tcc897") || hardware.startsWith("tcc803"));
    }

    static Set<String> propertyNames() {
        Set<String> keys = new LinkedHashSet<String>(IDENTITY_KEYS);
        for (Platform platform : APPROVED) keys.addAll(platform.properties.keySet());
        return keys;
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private VehiclePlatforms() { }
}
