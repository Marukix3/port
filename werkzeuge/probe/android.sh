#!/bin/bash
# Startet Android 13 (ARM, redroid) für die Prüfung und richtet es wie einen Handheld ein: mit Controller und brauchbarem Grafiktreiber.
set -e
cd "$(dirname "$0")"
sudo modprobe binder_linux devices="binder,hwbinder,vndbinder"
sudo modprobe uinput || true
# Ubuntu verbietet Programmen, die eigenen Nachbarprozesse zu lesen (Yama). Im Android-Kernel ist das ab Werk aus, was ein Gerät wirklich tut, steht im Bericht
sudo sysctl -q -w kernel.yama.ptrace_scope=0
mkfifo /tmp/pad
sudo nohup python3 pad.py /tmp/pad > /tmp/pad.txt 2>&1 &
sudo docker run -d --name a13 --privileged -p 5555:5555 redroid/redroid:13.0.0_64only-latest androidboot.redroid_gpu_mode=guest \
    androidboot.redroid_width=1920 androidboot.redroid_height=1080 androidboot.redroid_dpi=320 > /dev/null
for i in $(seq 1 60); do adb connect localhost:5555 > /dev/null 2>&1; [ "$(adb -s localhost:5555 shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 3; done

# Controller und Finger existieren auf dem Rechner, Android legt im Container aber keine Gerätedateien dafür an
cat /tmp/pad.txt
t=$(mktemp -d)
printf 'touch.deviceType = touchScreen\ntouch.displayId = overlay:1\ndevice.internal = 0\n' > "$t/finger.idc"      # Die Finger gehören zum zweiten Bildschirm
chmod 644 "$t/finger.idc"
sudo docker exec a13 mkdir -p /vendor/usr/idc
sudo docker cp "$t/finger.idc" a13:/vendor/usr/idc/Vendor_1234_Product_5678.idc
for ev in $(sed -n 's#.*/\(event[0-9]*\)$#\1#p' /tmp/pad.txt); do
    # Die Rechte müssen von Anfang an stimmen, Android öffnet die Datei sofort und nur einmal
    sudo docker exec a13 sh -c "umask 0; mknod -m 666 /dev/$ev c 13 $((64 + ${ev#event})) && ln /dev/$ev /dev/input/$ev; ls -la /dev/input"
done
sleep 3
adb -s localhost:5555 shell dumpsys input | grep -iE "x-box|port finger" | head -5 || { echo "Eingabegeräte in Android nicht zu sehen"; adb -s localhost:5555 shell logcat -d | grep -i eventhub | tail -20; }

# Farbformat BGRA im Software-Grafiktreiber nachrüsten, siehe bgra.c
t=$(mktemp -d)
echo 'void *dlopen(const char *a, int b) { return 0; } void *dlsym(void *a, const char *b) { return 0; }' > "$t/dl.c"
echo 'void AHardwareBuffer_acquire(void *b) {}' > "$t/nw.c"
gcc -shared -nostdlib -fPIC -Wl,-soname,libdl.so -o "$t/libdl.so" "$t/dl.c"
gcc -shared -nostdlib -fPIC -Wl,-soname,libnativewindow.so -o "$t/libnativewindow.so" "$t/nw.c"
gcc -O2 -shared -nostdlib -fPIC -ffreestanding -fno-stack-protector -Wl,-soname,libnativewinbgr.so -Wl,--no-as-needed -o "$t/libnativewinbgr.so" bgra.c -L"$t" -ldl -lnativewindow
sudo docker cp a13:/vendor/lib64/hw/vulkan.pastel.so "$t/vulkan.pastel.so"
sudo chown "$(id -u)" "$t/vulkan.pastel.so"
python3 - "$t/vulkan.pastel.so" <<'P'
import sys
b = open(sys.argv[1], 'rb').read()
alt, neu = b'libnativewindow.so\0', b'libnativewinbgr.so\0'
assert b.count(alt) == 1 and b'AHardwareBuffer_describe\0' in b, 'Grafiktreiber ist anders aufgebaut'
open(sys.argv[1], 'wb').write(b.replace(alt, neu))
P
chmod 644 "$t"/*.so
sudo docker cp "$t/libnativewinbgr.so" a13:/vendor/lib64/libnativewinbgr.so
sudo docker cp "$t/vulkan.pastel.so" a13:/vendor/lib64/hw/vulkan.pastel.so
sudo docker exec a13 ls -la /vendor/lib64/libnativewinbgr.so /vendor/lib64/hw/vulkan.pastel.so
