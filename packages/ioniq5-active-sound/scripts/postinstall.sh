#!/system/bin/sh
export PATH=/data/nemesis/bin:/sbin:/vendor/bin:/system/sbin:/system/bin:/system/xbin
export LD_LIBRARY_PATH=/vendor/lib:/system/lib

DEST="/storage/upgrade/active-sound/packs"
mkdir -p "$DEST"
chmod 755 /storage/upgrade/active-sound "$DEST"

SRC=""
for cand in \
    /storage/usb0/ActiveSound/packs \
    /mnt/media_rw/usb0/ActiveSound/packs \
    /storage/usb1/ActiveSound/packs \
    /mnt/media_rw/usb1/ActiveSound/packs \
    /storage/usb2/ActiveSound/packs \
    /mnt/media_rw/usb2/ActiveSound/packs
do
    if [ -d "$cand" ]; then
        SRC="$cand"
        break
    fi
done

if [ -n "$SRC" ]; then
    for fname in \
        studio-39x600-f9be664bfb38a709.aspack \
        studio-assets-53bd3039d6217198.zip
    do
        if [ -f "$SRC/$fname" ] && [ ! -f "$DEST/$fname" ]; then
            cp "$SRC/$fname" "$DEST/$fname.tmp"
            if [ $? -eq 0 ]; then
                mv "$DEST/$fname.tmp" "$DEST/$fname"
                chmod 644 "$DEST/$fname"
            else
                rm -f "$DEST/$fname.tmp"
            fi
        fi
    done
    sync
fi

# Start PortService right after install/update so the app leaves Android's stopped state immediately
am startservice -a com.grandeur5w.activesound.PREPARE_ON_WAKE --ez autoStart true -n com.grandeur5w.activesound/.PortService >/dev/null 2>&1

exit 0
