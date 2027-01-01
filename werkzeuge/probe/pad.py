#!/usr/bin/env python3
"""Nachgebaute Eingabegeräte für die Prüfung: ein Controller und ein Berührungsbildschirm für zwei Finger. Liest Befehle aus einer Warteschlange (FIFO):
„BTN_SOUTH 1“, „ABS_X 32767“ oder „FINGER“ mit Anfang und Ende beider Finger (je x0 y0 x1 y1) und der Dauer in Millisekunden."""
import sys
import time

from evdev import AbsInfo, UInput, ecodes as e

stick, knopf, kreuz = AbsInfo(0, -32768, 32767, 16, 128, 0), AbsInfo(0, 0, 255, 0, 0, 0), AbsInfo(0, -1, 1, 0, 0, 0)
ui = UInput({
    e.EV_KEY: [e.BTN_SOUTH, e.BTN_EAST, e.BTN_NORTH, e.BTN_WEST, e.BTN_TL, e.BTN_TR, e.BTN_SELECT, e.BTN_START, e.BTN_MODE, e.BTN_THUMBL, e.BTN_THUMBR],
    e.EV_ABS: [(e.ABS_X, stick), (e.ABS_Y, stick), (e.ABS_RX, stick), (e.ABS_RY, stick), (e.ABS_Z, knopf), (e.ABS_RZ, knopf), (e.ABS_HAT0X, kreuz), (e.ABS_HAT0Y, kreuz)],
}, name='Microsoft X-Box 360 pad', vendor=0x045e, product=0x028e, version=0x110)
bis = lambda m: AbsInfo(0, 0, m, 0, 0, 0)
glas = UInput({
    e.EV_KEY: [e.BTN_TOUCH],
    e.EV_ABS: [(e.ABS_MT_SLOT, bis(1)), (e.ABS_MT_TRACKING_ID, bis(65535)), (e.ABS_MT_POSITION_X, bis(1239)), (e.ABS_MT_POSITION_Y, bis(1079))],
}, name='Port Finger', vendor=0x1234, product=0x5678, version=1, input_props=[e.INPUT_PROP_DIRECT])
print('Geraet', ui.device.path, flush=True)
print('Geraet', glas.device.path, flush=True)


def finger(werte):
    a, b, dauer = werte[:4], werte[4:8], werte[8] / 1000
    n = max(2, int(dauer / 0.016))
    for k in range(n + 1):
        for s in (0, 1):
            glas.write(e.EV_ABS, e.ABS_MT_SLOT, s)
            if k == 0:
                glas.write(e.EV_ABS, e.ABS_MT_TRACKING_ID, 100 + s)
            for achse, i in ((e.ABS_MT_POSITION_X, 2 * s), (e.ABS_MT_POSITION_Y, 2 * s + 1)):
                glas.write(e.EV_ABS, achse, round(a[i] + (b[i] - a[i]) * k / n))
        if k == 0:
            glas.write(e.EV_KEY, e.BTN_TOUCH, 1)
        glas.syn()
        time.sleep(0.016)
    for s in (0, 1):
        glas.write(e.EV_ABS, e.ABS_MT_SLOT, s)
        glas.write(e.EV_ABS, e.ABS_MT_TRACKING_ID, -1)
    glas.write(e.EV_KEY, e.BTN_TOUCH, 0)
    glas.syn()


while True:
    for zeile in open(sys.argv[1]):
        name, *werte = zeile.split()
        if name == 'FINGER':
            finger([float(w) for w in werte])
            continue
        ui.write(e.EV_KEY if name.startswith('BTN') else e.EV_ABS, e.ecodes[name], int(werte[0]))
        ui.syn()
