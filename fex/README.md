# Die Prozessor-Übersetzung

Code Vein ist für PC-Prozessoren gemacht. Auf dem Handheld übersetzt [FEX](https://github.com/FEX-Emu/FEX) den Code beim Spielen. Die App bringt dafür eine eigene Fassung mit: FEX 2611.1 mit den [Änderungen von GameNative](https://github.com/GameNative/FEX) (Stand `gn-15`) und dazu den Patch in diesem Ordner. Sie liegt fertig in `app/assets/duo/fex.tzst`.

## Warum eine eigene

Spiele mit Kopierschutz reparieren beim Start ihren eigenen Code: Sie schicken fehlende Bytes durch ein Rohr (Named Pipe) und lassen Windows sie direkt in den Code schreiben. FEX sperrt Seiten, deren Code schon gelaufen ist, gegen Schreiben, damit es Änderungen bemerkt. Schreibt das Spiel selbst, geht das gut. Schreibt Windows im Auftrag des Spiels, schlägt der Aufruf fehl, und die Lücken bleiben. FEX hat dafür bisher nur eine Ausnahme für ein einziges Spiel.

Der Patch gibt solche Seiten für die Dauer des Aufrufs frei und übersetzt sie danach neu. Die Prüfung in `werkzeuge/probe/probe.c` stellt das nach (`reparieren`): Ohne den Patch scheitert schon die erste Lücke, mit ihm gehen alle.

Am Spiel und an seinem Kopierschutz ändert das nichts. Windows verhält sich damit nur so, wie es das auf dem PC auch tut.

Dazu kommen zwei kleine Korrekturen und ein paar Zähler, die die App für den Bericht ausliest. Alles steht im Kopf des Patches.

## Selbst bauen

```sh
./fex/bauen.sh
```

Das Skript lädt die Quelltexte und den Compiler und legt `app/assets/duo/fex.tzst` neu an. Gebraucht werden git, cmake, ninja, python3 und zstd.
