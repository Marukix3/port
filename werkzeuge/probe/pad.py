#!/usr/bin/env python3
"""Ein nachgebauter Controller für die Prüfung. Liest Befehle wie „BTN_SOUTH 1“ oder „ABS_X 32767“ aus einer Warteschlange (FIFO)."""
import sys

from evdev import AbsInfo, UInput, ecodes as e

stick, knopf, kreuz = AbsInfo(0, -32768, 32767, 16, 128, 0), AbsInfo(0, 0, 255, 0, 0, 0), AbsInfo(0, -1, 1, 0, 0, 0)
ui = UInput({
    e.EV_KEY: [e.BTN_SOUTH, e.BTN_EAST, e.BTN_NORTH, e.BTN_WEST, e.BTN_TL, e.BTN_TR, e.BTN_SELECT, e.BTN_START, e.BTN_MODE, e.BTN_THUMBL, e.BTN_THUMBR],
    e.EV_ABS: [(e.ABS_X, stick), (e.ABS_Y, stick), (e.ABS_RX, stick), (e.ABS_RY, stick), (e.ABS_Z, knopf), (e.ABS_RZ, knopf), (e.ABS_HAT0X, kreuz), (e.ABS_HAT0Y, kreuz)],
}, name='Microsoft X-Box 360 pad', vendor=0x045e, product=0x028e, version=0x110)
print('Controller da:', ui.device.path, flush=True)
while True:
    for zeile in open(sys.argv[1]):
        name, wert = zeile.split()
        ui.write(e.EV_KEY if name.startswith('BTN') else e.EV_ABS, e.ecodes[name], int(wert))
        ui.syn()
