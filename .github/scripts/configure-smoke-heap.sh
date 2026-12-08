#!/usr/bin/env bash
set -euo pipefail

if [[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" != "1" ]]; then
    echo "Heap configuration is only supported on disposable CI emulators." >&2
    exit 1
fi

adb root
adb wait-for-device
if [[ "$(adb shell id -u | tr -d '\r')" != "0" ]]; then
    echo "A root-capable emulator is required for smoke heap configuration." >&2
    exit 1
fi

# ART reads these when Zygote starts; changing only the AVD heap does not
# override the system image's separate per-application growth limit.
adb shell stop
adb shell setprop sys.boot_completed 0
adb shell setprop dalvik.vm.heapsize 256m
adb shell setprop dalvik.vm.heapgrowthlimit 256m
adb shell start

for attempt in {1..60}; do
    if [[ "$(adb shell getprop sys.boot_completed | tr -d '\r')" == "1" ]]; then
        for property in dalvik.vm.heapsize dalvik.vm.heapgrowthlimit; do
            actual="$(adb shell getprop "$property" | tr -d '\r')"
            if [[ "$actual" != "256m" ]]; then
                echo "Unexpected $property=$actual; expected 256m." >&2
                exit 1
            fi
        done
        echo "Verified 256 MiB ART heap and application growth limit."
        exit 0
    fi
    sleep 2
done
echo "Android framework did not finish restarting within 120 seconds." >&2
exit 1
