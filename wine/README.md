# Die ntdll.dll

`ntdll.dll` ist der unterste Teil von Windows. Jeder Fehler in einem Programm und jeder Systemaufruf läuft durch sie. Der Windows-Teil der App ist [Proton in der Fassung von GameNative](https://github.com/GameNative/proton-wine) (Stand `proton-11.0-3-20261229`). Für Code Vein tauscht die App darin nur diese eine Datei gegen ihre eigene aus, für andere Spiele legt sie das Original zurück. Die eigene Fassung liegt fertig in `app/assets/duo/ntdll.dll`.

## Warum eine eigene

In Spielen mit Kopierschutz ist ein Teil des Codes verschleiert. Passiert dort ein Fehler, sucht Windows auf dem Stapel, wer ihn behandeln soll, und findet dabei auch sinnlose Werte. Auf dem PC macht das nichts. Hier las die Suche außerhalb ihrer Tabelle, löste dabei selbst einen Fehler aus, suchte von vorn und so weiter, bis der Stapel voll war. Der Hauptthread verschwand dann ohne jede Meldung, und auf dem Bildschirm blieb nur das Startbild stehen.

## Was die Patches machen

- **0001** liest nicht mehr außerhalb der Tabelle. Von den Entwicklern von GameNative, dort noch nicht übernommen.
- **0002** lässt den Stapel in Ruhe, wenn ein Spiel selbst einen Systemaufruf macht, ohne den Umweg über `ntdll.dll`. Bisher waren danach zwei Werte darauf überschrieben. Ebenfalls von GameNative.
- **0003** erkennt eine Suche, die auf der Stelle tritt. Von GameNative für Code Vein geschrieben, noch nicht übernommen.
- **0004** beendet die Suche, wenn es nicht weitergeht, so wie Windows das auch tut.
- **0005** schreibt für den Bericht auf, an welchen Stellen Fehler auftraten und wer das Programm beendet hat.
- **0006** reicht eine Fahne des Prozessors weiter, die sonst verloren geht, wenn ein Thread kurz angehalten wird. Gehört zu Patch 0031 in [`fex/`](../fex/README.md).

Am Spiel und an seinem Kopierschutz ändert das nichts. Vier solche Fälle sind in `werkzeuge/probe/probe.c` (`fehler`) nachgestellt und laufen bei jeder Prüfung mit.

## Selbst bauen

```sh
./wine/bauen.sh
```

Das Skript lädt die Quelltexte und den Compiler und legt `app/assets/duo/ntdll.dll` neu an. Gebraucht werden git, autoconf, flex, bison, gcc, make und python3. Ohne die sechs Patches kommt dabei bis auf den Zeitstempel genau die Datei heraus, die GameNative ausliefert.

Wine steht unter der LGPL 2.1 oder neuer.
