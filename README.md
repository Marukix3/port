# Code Vein Port

Startet deine PC-Version von Code Vein auf Android-Handhelds mit zwei Bildschirmen, gebaut für den AYN Thor. Oben läuft das Spiel, unten liegen Items, Menü und Karte wie auf einem DS. Alles unten kommt live aus dem laufenden Spiel, nichts davon ist nachgezeichnet.

**[APK herunterladen](https://github.com/Marukix3/port/releases/latest/download/CodeVeinPort.apk)** (rund 600 MB)

![Aufteilung der beiden Bildschirme](bilder/aufteilung.png)

*Das Bild zeigt ein einfaches Testspiel, das seine Anzeigen an denselben Stellen hat wie Code Vein.*

Inoffizielles Fanprojekt, nicht von Bandai Namco, Valve, AYN oder GameNative. Spieldateien sind nicht dabei, du brauchst dein eigenes Spiel.

## Was du brauchst

- den AYN Thor oder ein anderes Android-Gerät mit Snapdragon-Chip
- Code Vein für den PC: in deinem Steam-Konto oder als ganzer Spielordner mit `CodeVein.exe`
- genug freien Speicher

Spiele, die du in einer anderen App wie GameHub oder GameNative geladen hast, kann diese App nicht benutzen. Android lässt keine App an die Dateien einer anderen.

## Einrichten

1. Ist die App GameNative installiert, musst du sie vorher deinstallieren. Beide können nicht nebeneinander liegen. **Spiele und Spielstände, die nur dort liegen, sind danach weg**, sichere sie also vorher.
2. Lade die APK herunter und installiere sie. Android fragt dabei, ob du Apps aus dieser Quelle erlaubst.
3. Öffne die App und tippe unten auf „Code Vein einrichten“.

**Über Steam, am einfachsten:** Wähle „Spiel aus Steam“ und melde dich an. Such Code Vein oben in der Bibliothek und lade es herunter. Tippe danach unten auf „Fertig“, das Spiel richtet sich von selbst ein.

**Mit einem Spielordner:** Kopiere den ganzen Ordner vom PC auf das Gerät, die SD-Karte oder einen USB-Stick. Wähle „Spielordner mit EXE“ und erlaube den Zugriff auf Dateien. Mit „Android-Dateiauswahl“ öffnest du die normalen Dateien von Android und tippst dort `CodeVein.exe` an. Liegt das Spiel auf einem USB-Stick, nimm „Ganzen Ordner auswählen“. „In die App kopieren“ ist danach die beste Wahl. Melde dich außerdem einmal bei Steam an, denn das Spiel hat einen Kopierschutz und startet sonst wahrscheinlich nicht.

Tippe zum Schluss auf „Starten“. Beim ersten Mal lädt die App den Windows-Teil herunter, das dauert einige Minuten.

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

Mit zwei Fingern kannst du Menü und Karte vergrößern und schieben. Code Vein läuft weiter, während sein Menü offen ist. Öffne es also nur an sicheren Stellen.

## Wenn es ruckelt

Auf der Startseite stehen unter „Leistung“ vier Voreinstellungen. „Ausgewogen“ ist am Anfang gewählt, „Flüssig“ zeichnet gröber und erlaubt bis zu 60 Bilder pro Sekunde. Über „Mehr“ und „30 s messen“ siehst du, was eine Einstellung wirklich bringt.

## Stand

Geprüft wird jede Fassung automatisch auf einem echten Android 13 mit ARM-Prozessor und zwei Bildschirmen, mit einem eigenen kleinen Windows-Programm als Testspiel: einrichten, starten, beide Bildschirme, Berührungen, Controller, anhalten, beenden, Spielstände.

Noch nicht geprüft sind Code Vein selbst, Direct3D, die Bildrate und der AYN Thor. Die Positionen der Anzeigen sind in Spielbildern der PC-Version gemessen. Sitzt etwas daneben, lässt es sich unter „Mehr“ und „Ausschnitte anpassen“ verschieben.

Oben bleiben die kleinen Anzeigen des Spiels zu sehen, weil Code Vein sie fest im Bild hat.

## Fehler melden

Spiele kurz und tippe dann auf „Mehr“ und „Bericht speichern“. Der Bericht liegt danach unter `Dokumente/Port-Bericht.zip`. Er enthält technische Angaben, ein Bild des Spiels, den Aufbau der Spieldaten und die Gründe früherer Abstürze. Zeilen zu Konten lässt die App weg.

## Selbst bauen

Gebraucht werden Python 3, Java 21, `dx` (Paket `dalvik-exchange`) und `apksigner`.

```sh
./werkzeuge/holen.sh
python3 werkzeuge/bauen.py --laufzeit teile/gamenative.apk --android teile/android.jar --klassen teile/gamenative.jar --ziel Port.apk --signatur app/signatur.bin
```

Der eigene Code liegt in `app/`, die Werkzeuge und die Prüfung in `werkzeuge/`. Mit geändertem Code passt `app/signatur.bin` nicht mehr, dann lässt du `--signatur` weg und signierst mit deinem eigenen Schlüssel.

## Dank und Lizenz

- Der Windows-Teil ist [GameNative 1.4.3](https://github.com/utkarshdalal/GameNative/tree/v1.4.3) (GPL-3.0) mit Wine, FEX, DXVK und weiteren Projekten. Geändert sind die Startseite, die Bildausgabe für den zweiten Bildschirm, Name und Symbol. Update-Hinweis und Nutzungsstatistik sind abgeschaltet. Was genau geändert wird, steht in `werkzeuge/bauen.py`.
- [SilksongAndroid](https://github.com/jakobkhansen/SilksongAndroid) (MIT) hat beschrieben, wie der AYN Thor Tasten zwischen den Bildschirmen verteilt.
- Vorbild für die Aufteilung ist [Elden DS](https://github.com/Hargels/elden-DS).

Dieses Projekt steht unter der [GPL-3.0](LICENSE). Code Vein gehört Bandai Namco Entertainment.
