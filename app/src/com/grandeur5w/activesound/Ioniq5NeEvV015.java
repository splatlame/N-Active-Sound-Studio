package com.grandeur5w.activesound;

import com.grandeur5w.systemcompat.FrameworkStateVerifier;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Installation profile for the 2023 US Hyundai Ioniq 5 SEL (NE EV, Gen5W V015, Gen3 CAN-FD). */
public final class Ioniq5NeEvV015 {
    static final int MODELED_FORWARD_GEARS = 8;

    private Ioniq5NeEvV015() { }

    public static final FrameworkStateVerifier.Manifest FRAMEWORK = new FrameworkStateVerifier.Manifest(
        new FrameworkStateVerifier.Entry[]{
            new FrameworkStateVerifier.Entry("/system/framework/automotive.odex", "dd72e04bce0a2b4bda1506308ac21f91002c1436553b8156c345cc4313661338", 5323528L),
            new FrameworkStateVerifier.Entry("/system/framework/com.hkmc.ext.hcan.odex", "820017b5428f050c7bdfb37336c6a1343fc276079e843f29f7ec8532a8e6e36d", 216720L),
            new FrameworkStateVerifier.Entry("/system/framework/com.infobank.odex", "687943592c14918f5042f3cb91de42cf05dad7a547ae031978b8e20db1bd1bb8", 3337840L),
            new FrameworkStateVerifier.Entry("/system/framework/framework2.odex", "00d62f627875e9bc2ada061761c70e2dda7ef15a0c1913c085563474d2ffa3e6", 1921072L),
            new FrameworkStateVerifier.Entry("/system/bin/hscand", "04ad3867bfc4a7382c5c5fb5430916bcaa1646ab5cb78eacfdef6a3c72116f0f", 13584L)
        },
        new FrameworkStateVerifier.Entry("/system/framework/automotive-service.jar", "b5e942f93a6632070a6a83b6a6073e2ae3e3e6b83a4d2a8f21fcb6e26a67d9d1", 313L),
        new FrameworkStateVerifier.Entry("/system/framework/automotive-service.odex", "607597bd89c444ee5300e61c62a6a01f5c33d8ca740f8d726d6ee89fbb9066e4", 4921208L),
        null
    );

    static VehiclePlatforms.Platform create() {
        Map<String, String> identity = new LinkedHashMap<String, String>();
        identity.put("ro.build.fingerprint", "ecohmc/wp_daudioplus_ecohmc_us/wp_daudioplus_ecohmc_us:4.4.2/KVT49L/eng.vmadmin.20260507.094910:user/dev-keys");
        identity.put("ro.product.name", "wp_daudioplus_neev23_us");
        identity.put("ro.build.version.incremental", "eng.vmadmin.20260507.094910");
        identity.put("ro.build.version.release", "4.4.2");
        identity.put("ro.hardware", "tcc803x");
        identity.put("ro.build.product", "NEEV23.USA.0000.V015.012.260507");
        identity.put("sys.product.partnumber", "96560GI700");

        return new VehiclePlatforms.Platform("neev23-usa-v015-260507", "Hyundai Ioniq 5 SEL (NE EV)",
                VehiclePlatforms.Powertrain.EV, 19, identity, FRAMEWORK, Ioniq5NeEvInput.FACTORY,
                0, MODELED_FORWARD_GEARS, VehicleAudioOutput.OEM_MIX_V039, VehiclePerformance.STANDARD,
                Collections.<String>emptySet());
    }
}
