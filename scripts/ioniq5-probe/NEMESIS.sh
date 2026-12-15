#!/system/bin/sh
export PATH=/sbin:/vendor/bin:/system/sbin:/system/bin:/system/xbin
export LD_LIBRARY_PATH=/vendor/lib:/system/lib

OUT_DIR="./ioniq5-probe"
FW_DIR="$OUT_DIR/framework"
mkdir -p "$OUT_DIR"
mkdir -p "$FW_DIR"

# 1. System properties & environment
getprop > "$OUT_DIR/getprop.txt" 2>&1

{
    print -r -- "=== UNAME ==="
    uname -a
    print -r -- "=== ID ==="
    id
    print -r -- "=== DF ==="
    df
    print -r -- "=== MOUNT ==="
    mount
    print -r -- "=== STORAGE UPGRADE ==="
    ls -la /storage/upgrade
    print -r -- "=== CPUCTL ==="
    ls -la /dev/cpuctl
    ls -la /dev/cpuctl/apps
    print -r -- "=== NEMESIS ==="
    /system/xbin/nemesis version
    /system/xbin/nemesis pkg-list
    print -r -- "=== SERVICE LIST ==="
    service list
    print -r -- "=== FRAMEWORK LISTING ==="
    ls -la /system/framework
} > "$OUT_DIR/sysinfo.txt" 2>&1

# 2. Copy stock framework files needed for FrameworkStateVerifier & offline signal/audio inspection
for f in \
    /system/framework/automotive.odex \
    /system/framework/automotive.jar \
    /system/framework/automotive-service.odex \
    /system/framework/automotive-service.jar \
    /system/framework/com.hkmc.ext.hcan.odex \
    /system/framework/com.hkmc.ext.hcan.jar \
    /system/framework/com.infobank.odex \
    /system/framework/framework2.odex \
    /system/bin/hscand
do
    if [ -f "$f" ]; then
        cp "$f" "$FW_DIR/" 2>> "$OUT_DIR/copy_errors.txt"
    fi
done

TARGET_DIR="$(getprop ro.mobis.targetdir)"
if [ -n "$TARGET_DIR" ] && [ -f "$TARGET_DIR/featurexml.cfg" ]; then
    cp "$TARGET_DIR/featurexml.cfg" "$FW_DIR/featurexml.cfg" 2>> "$OUT_DIR/copy_errors.txt"
fi

# 3. Ensure BOOTCLASSPATH is populated for app_process (usb-handler may not inherit it)
if [ -z "$BOOTCLASSPATH" ]; then
    for rc in /init.environ.rc /init.rc; do
        if [ -f "$rc" ]; then
            while IFS= read -r line; do
                case "$line" in
                    *"export BOOTCLASSPATH "*)
                        BOOTCLASSPATH="${line#*export BOOTCLASSPATH }"
                        export BOOTCLASSPATH
                        break
                        ;;
                esac
            done < "$rc"
        fi
        if [ -n "$BOOTCLASSPATH" ]; then
            break
        fi
    done
fi
print -r -- "BOOTCLASSPATH=$BOOTCLASSPATH" > "$OUT_DIR/probe_env.txt"

# 4. Run Dalvik read-only probe + 30-second passive @hscan_mux capture
TMP_JAR="/data/local/tmp/ioniq5_probe.jar"
TMP_CACHE="/data/local/tmp/ioniq5_probe_cache"
rm -rf "$TMP_CACHE" "$TMP_JAR"
mkdir -p "$TMP_CACHE/dalvik-cache"

if [ -f "./probe.jar" ]; then
    cp "./probe.jar" "$TMP_JAR"
    chmod 644 "$TMP_JAR"
    ANDROID_DATA="$TMP_CACHE" CLASSPATH="$TMP_JAR" \
        /system/bin/app_process /system/bin Ioniq5Probe "$OUT_DIR" \
        > "$OUT_DIR/probe_stdout.txt" 2>&1
    PROBE_RC=$?
    print -r -- "probe_exit=$PROBE_RC" >> "$OUT_DIR/probe_env.txt"
else
    print -r -- "ERROR: ./probe.jar missing on USB" > "$OUT_DIR/probe_stdout.txt"
fi

# 5. Cleanup temp files & flush USB writes
rm -rf "$TMP_CACHE" "$TMP_JAR"
sync
exit 0
