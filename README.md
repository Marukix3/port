# Code Vein Port

Startet deine PC-Version von Code Vein auf Android-Handhelds mit zwei Bildschirmen, gebaut für den AYN Thor. Oben läuft das Spiel, unten liegen Items, Menü und Karte wie auf einem DS. Alles unten kommt live aus dem laufenden Spiel, nichts davon ist nachgezeichnet.

**[APK herunterladen](https://github.com/Marukix3/port/releases/latest/download/CodeVeinPort.apk)** (rund 600 MB)

![Aufteilung der beiden Bildschirme](bilder/aufteilung.png)

*Das Bild zeigt ein einfaches Testspiel, das seine Anzeigen an denselben Stellen hat wie Code Vein.*

Inoffizielles Fanprojekt, nicht von Bandai Namco, Valve, AYN oder GameNative. Spieldateien sind nicht dabei, du brauchst dein eigenes Spiel.

## Was du brauchst

- den AYN Thor oder ein anderes Android-Gerät mit Snapdragon-Chip
- Code Vein für den PC, entweder schon in GameHub Lite geladen, als Ordner vom PC oder in deinem Steam-Konto
- genug freien Speicher. Beim Übernehmen liegt das Spiel kurz doppelt auf dem Gerät

## Einrichten

1. Ist die App GameNative installiert, musst du sie vorher deinstallieren. Beide können nicht nebeneinander liegen. **Spiele und Spielstände, die nur dort liegen, sind danach weg**, sichere sie also vorher.
2. Lade die APK herunter und installiere sie. Android fragt dabei, ob du Apps aus dieser Quelle erlaubst.
3. Öffne die App und hol das Spiel auf einem dieser Wege:

| Dein Spiel liegt … | So geht es |
| --- | --- |
| in GameHub Lite | Tippe unten auf „Aus GameHub Lite holen“, dann oben auf „Diesen Ordner verwenden“ und „Zulassen“. Die App findet Code Vein selbst. |
| auf dem PC | Kopiere den ganzen Spielordner auf das Gerät, die SD-Karte oder einen USB-Stick. Tippe auf „Spielordner wählen“, öffne den Ordner mit `CodeVein.exe`, dann „Diesen Ordner verwenden“ und „Zulassen“. |
| nur in deinem Steam-Konto | Tippe auf „Über Steam laden“, melde dich an und lade Code Vein in der Bibliothek herunter. |

4. Tippe auf „In die App kopieren“. Das dauert einige Minuten. Das Original bleibt liegen, du kannst es danach selbst löschen.
5. Tippe auf „Starten“. Beim ersten Mal erscheint ein QR-Code: Öffne die Steam-App auf deinem Handy, tippe dort auf „Steam Guard“ und scanne ihn. Das Spiel hat einen Kopierschutz und fragt bei Steam nach, ob es dir gehört. Das ist nur einmal nötig.
6. Danach startet das Spiel von selbst. Beim ersten Mal lädt die App den Windows-Teil herunter, das dauert einige Minuten. Unten steht die ganze Zeit, was gerade passiert.

Eine neue Fassung installierst du einfach über die alte, Spiel und Spielstände bleiben erhalten.

## Im Spiel

| Unten | Was es macht |
| --- | --- |
| Items | Dein ausgewähltes Item groß, dazu Leben, Begleiter, Gaben und Minikarte. Antippen benutzt das Item, Wischen oder die Pfeile wechseln es. |
| Alle Items | Öffnet das Schnellmenü des Spiels. |
| Menü | Öffnet das Menü des Spiels. Du bedienst es mit dem Finger oder dem Controller. |
| Karte | Die Minikarte groß, sie läuft beim Spielen mit. |
| Ganze Karte | Die Karte des Gebiets aus dem Menü, groß. |
| Mehr | Bildrate, Anhalten, Beenden, Ausschnitte verschieben, Tastatur und Maus, Bericht. |

Code Vein startet mit dem echten Steam im Hintergrund. Sein Kopierschutz braucht das, und Online-Koop geht nur damit. Mit Code Vein ist der Koop noch nicht getestet.

Mit zwei Fingern kannst du Menü und Karte vergrößern und schieben. Code Vein läuft weiter, während sein Menü offen ist. Öffne es also nur an sicheren Stellen.

## Wenn kein Bild kommt

Code Vein startet manchmal langsam. Auch auf dem PC [berichten Spieler von 5 bis 10 Minuten](https://steamcommunity.com/app/678960/discussions/0/599656544865368205/), bis überhaupt etwas zu sehen ist. So lange bleibt oben das Titelbild stehen, und unten steht, ob das Spiel noch arbeitet. Bleib solange in der App, sonst hält das Spiel an.

Tut das Spiel nichts mehr, stürzt es ab oder beendet es sich vorher selbst, startet die App es von selbst mit der nächsten Grafikeinstellung, insgesamt gibt es drei. Die, mit der ein Bild kam, behält sie. Hilft keine, tippe auf „Bericht speichern“. Der Bericht liegt danach unter „Dokumente“.

## Wenn es ruckelt

Auf der Startseite stehen unter „Leistung“ vier Voreinstellungen. „Ausgewogen“ ist am Anfang gewählt, „Flüssig“ zeichnet gröber und erlaubt bis zu 60 Bilder pro Sekunde. Über „Mehr“ und „30 s messen“ siehst du, was eine Einstellung wirklich bringt.

## Stand

Geprüft wird jede Fassung automatisch auf einem echten Android 13 mit ARM-Prozessor und zwei Bildschirmen, mit einem eigenen kleinen Windows-Programm als Testspiel: einrichten, starten, beide Bildschirme, Berührungen, Controller, anhalten, beenden, Spielstände.

Mit Code Vein selbst klappen auf dem AYN Thor bisher das Einrichten, die Anmeldung und der Start: Mit Version 1.6 kam es über sein Startbild hinaus und lud 40 Sekunden lang seine eigenen Daten, dann stürzte es ab. Woran das liegt, ist noch nicht sicher. Version 1.7 lädt viel schneller, behebt mehrere Fehler in der Übersetzung und zeichnet die letzten Schritte vor einem Absturz auf. Die Bildrate ist noch nicht gemessen. Die Positionen der Anzeigen sind in Spielbildern der PC-Version gemessen. Sitzt etwas daneben, lässt es sich unter „Mehr“ und „Ausschnitte anpassen“ verschieben.

Oben bleiben die kleinen Anzeigen des Spiels zu sehen, weil Code Vein sie fest im Bild hat.

## Fehler melden

Spiele kurz und tippe dann auf „Mehr“ und „Bericht speichern“. Der Bericht liegt danach unter `Dokumente/Port-Bericht.zip`. Er enthält technische Angaben, ein Bild des Spiels, den Aufbau der Spieldaten, die Gründe früherer Abstürze und eine kurze Messung, womit das Spiel gerade beschäftigt ist. Zeilen zu Konten lässt die App weg.

## Selbst bauen

Gebraucht werden Python 3, Java 21, `dx` (Paket `dalvik-exchange`) und `apksigner`.

```sh
./werkzeuge/holen.sh
python3 werkzeuge/bauen.py --laufzeit teile/gamenative.apk --android teile/android.jar --klassen teile/gamenative.jar --ziel Port.apk --signatur app/signatur.bin
```

Der eigene Code liegt in `app/`, die Werkzeuge und die Prüfung in `werkzeuge/`. Mit geändertem Code passt `app/signatur.bin` nicht mehr, dann lässt du `--signatur` weg und signierst mit deinem eigenen Schlüssel.

## Dank und Lizenz

- Der Windows-Teil ist [GameNative 1.4.3](https://github.com/utkarshdalal/GameNative/tree/v1.4.3) (GPL-3.0) mit Wine, FEX, DXVK und weiteren Projekten. Geändert sind die Startseite, die Bildausgabe für den zweiten Bildschirm, Name und Symbol, dazu ein behobener Absturz beim Beenden. Update-Hinweis und Nutzungsstatistik sind abgeschaltet. Was genau geändert wird, steht in `werkzeuge/bauen.py`.
- Die Prozessor-Übersetzung ist [FEX](https://github.com/FEX-Emu/FEX) (MIT) mit den [Änderungen von GameNative](https://github.com/GameNative/FEX) und sechs eigenen. Was die machen und wie man sie baut, steht in [`fex/`](fex/README.md).
- Die `ntdll.dll` ist die aus [GameNatives Proton](https://github.com/GameNative/proton-wine) (LGPL 2.1 oder neuer) mit sechs Korrekturen, drei davon von den Entwicklern von GameNative. Mehr dazu in [`wine/`](wine/README.md).
- [SilksongAndroid](https://github.com/jakobkhansen/SilksongAndroid) (MIT) hat beschrieben, wie der AYN Thor Tasten zwischen den Bildschirmen verteilt.
- Vorbild für die Aufteilung ist [Elden DS](https://github.com/Hargels/elden-DS).

Dieses Projekt steht unter der [GPL-3.0](LICENSE). Code Vein gehört Bandai Namco Entertainment.
