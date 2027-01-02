# Die Prozessor-Übersetzung

Code Vein ist für PC-Prozessoren gemacht. Auf dem Handheld übersetzt [FEX](https://github.com/FEX-Emu/FEX) den Code beim Spielen. Die App bringt dafür eine eigene Fassung mit: FEX 2611.1 mit den [Änderungen von GameNative](https://github.com/GameNative/FEX) (Stand `gn-15`) und dazu den sechs Patches in diesem Ordner. Sie liegt fertig in `app/assets/duo/fex.tzst`.

## Warum eine eigene

Spiele mit Kopierschutz haben einen großen Abschnitt, in dem Code und Daten bunt gemischt liegen und der sich beim Start selbst ändert. Damit kommt FEX bisher schlecht zurecht. Um Änderungen zu bemerken, sperrt es jede Seite, deren Code schon einmal lief, gegen Schreiben. Das hat zwei Folgen:

- **Windows darf dort nichts mehr ablegen.** Fragt das Spiel nach der Uhrzeit und will das Ergebnis neben seinem Code haben, schlägt der Aufruf fehl. Auch seinen eigenen Code repariert es so: Fehlende Stücke kommen durch ein Rohr (Named Pipe), und Windows soll sie an ihren Platz schreiben. Die Lücken bleiben dann offen.
- **Es wird extrem langsam.** Jedes Schreiben neben Code kostet etwa 40 Mikrosekunden statt ein paar Nanosekunden.

Das ist kein Einzelfall: Für andere Spiele mit Kopierschutz ist dasselbe [beschrieben](https://github.com/Droid-Deck/DroidDeck/issues/3579).

Dazu kommt noch etwas. Der geschützte Code hebt seine Werte an krummen Stellen im Speicher auf und tauscht sie dort mit einem Befehl, der nicht unterbrochen werden darf (`XCHG`). Ein ARM-Prozessor kann das an solchen Stellen nicht und meldet einen Fehler, den dann Linux, Wine und FEX nacheinander bearbeiten. Code Vein macht das beim Start über 100.000-mal in der Sekunde.

## Was die Patches machen

- **0028** gibt gesperrte Seiten für die Dauer der wichtigsten Aufrufe frei. Dazu kommen Zähler, die die App für den Bericht ausliest.
- **0029** sperrt solche Abschnitte gar nicht mehr. Stattdessen vergleicht jedes übersetzte Stück beim Betreten, ob der Code noch derselbe ist, und wird sonst neu übersetzt. Eingeschaltet wird das mit `FEX_VALIDATEDCODE=1`, die App tut das nur für Code Vein.
- **0030** schaut vor jedem solchen Tausch selbst nach, ob die Stelle krumm liegt, und erledigt ihn dann ohne den Umweg über einen Fehler.
- **0031** gibt einem Thread, der kurz angehalten wurde, alles genau so zurück, wie es war. Bisher gingen dabei eine Fahne des Prozessors, der Speicher gleich unter dem Stapel und die eingestellte Genauigkeit für Kommazahlen verloren.
- **0032** setzt eine Fahne nach einfachen Befehlen wie `AND` und `XOR` so, wie es jeder echte Prozessor tut. Vorgeschrieben ist sie dort nicht, aber Programme können sie sehen.
- **0033** merkt sich die letzten Schritte vor einem Absturz, für den Bericht. Eingeschaltet wird das mit `FEX_PORTTRACE`, die App tut das nur, bis Code Vein einmal gelaufen ist.

Gemessen auf einem ARM-Server, im Windows-Teil dieser App:

| | bisher | jetzt |
|---|---|---|
| Daten neben Code ändern | 37 µs | 0,004 µs |
| Code ändern und ausführen | 49 µs | 14 µs |
| Windows-Aufrufe, deren Ergebnis neben Code landet | schlagen fehl | gehen |
| 20.000 Lücken im eigenen Code schließen | geht nicht | 1,5 s |
| Werte an krummen Stellen tauschen | 6 bis 8 µs | 0,05 µs |

Code in so einem Abschnitt läuft dafür zwei- bis dreimal langsamer. Der eigentliche Code des Spiels liegt woanders und bleibt so schnell wie vorher.

Am Spiel und an seinem Kopierschutz ändert das nichts. Windows verhält sich damit nur so, wie es das auf dem PC auch tut. Nachgestellt ist das in `werkzeuge/probe/probe.c` (`reparieren`), das läuft bei jeder Prüfung mit.

Dazu haben 12.500 zufällig erzeugte Programme, die so gebaut sind wie geschützter Code, auf einem echten PC-Prozessor und mit dieser Übersetzung gerechnet. Die Ergebnisse sind alle gleich, auch wenn ein anderer Thread ständig dazwischenfunkt.

## Selbst bauen

```sh
./fex/bauen.sh
```

Das Skript lädt die Quelltexte und den Compiler und legt `app/assets/duo/fex.tzst` neu an. Gebraucht werden git, cmake, ninja, python3 und zstd.
