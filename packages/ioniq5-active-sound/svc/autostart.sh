#!/system/bin/sh
export PATH=/data/nemesis/bin:/sbin:/vendor/bin:/system/sbin:/system/bin:/system/xbin
export LD_LIBRARY_PATH=/vendor/lib:/system/lib

# Wait until ActivityManager is registered, then start PortService immediately
# (well before BOOT_COMPLETED) so library, pack, CAN-FD, and audio warm up ASAP.
i=0
while [ "$i" -lt 60 ]; do
    if service check activity 2>/dev/null | grep -q "found"; then
        out=$(am startservice -a com.grandeur5w.activesound.PREPARE_ON_WAKE --ez autoStart true -n com.grandeur5w.activesound/.PortService 2>&1)
        case "$out" in
            *"Starting service:"*)
                print -r -- "autostart: PortService started at tick $i"
                exit 0
                ;;
        esac
    fi
    sleep 1
    i=$((i + 1))
done

am broadcast -a com.hkmc.intent.action.SYSTEM_POWERON -n com.grandeur5w.activesound/.StudioWakeReceiver >/dev/null 2>&1
exit 0
