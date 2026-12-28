# Benutzeroberfläche

<a id="sec-window"></a>

## Fenster und Menüs

Das Hauptfenster enthält eine Menüleiste, die Ausführungssteuerung, die
Registerkarten und eine Statuszeile. Das Handbuch öffnet sich in einem eigenen,
nicht modalen Fenster.

<a id="sec-file-menu"></a>

### Datei

- **Neu**: startet ein frisches Projekt und eine neue Maschine.
- **Session laden…**: öffnet eine gespeicherte `.sysomat`-Datei.
- **Session speichern…**: speichert Maschine, Projekt, Module und Einstellungen.
- **Beenden**: schließt das Fenster und beendet den Ausführungs-Executor.

<a id="sec-view-menu"></a>

### Ansicht

**Sprache** wechselt Deutsch/Englisch zur Laufzeit. **Theme** wechselt zwischen
Workbench und Phosphor. Technische Register-, Assembler- und Fehlernamen bleiben
unverändert.

<a id="sec-help-menu"></a>

### Hilfe

**Nutzerhandbuch (F1)** öffnet diese modulare Dokumentation mit Seitenauswahl.
**Über** zeigt die Projektbeschreibung.

<a id="sec-execution"></a>

## Ausführung steuern

| Steuerung | Wirkung |
|---|---|
| Schritt | Führt eine Instruktion aus oder einen Leerlauftakt. |
| Mikroschritt | Bewegt nur die Ereignisauswahl durch den letzten manuellen Schritt. |
| Start | Startet die Ausführung mit dem eingestellten Tempo. |
| Pause | Hält die Ausführung an. |
| Reset | Stellt den letzten Sitzungs-Basisstand wieder her. |
| Tempo | Setzt die Wanduhr-Taktung, nicht die logische Zeit. |

Klicke eine Disassembly-Zeile oder wähle sie mit der Tastatur aus, um einen
Haltepunkt mit **Enter** oder **Leertaste** umzuschalten.

<a id="sec-views"></a>

## Ansichten

Die Registerkarten zeigen unter anderem Systemübersicht, Editor, Register,
Speicher, Synchronisation und Ereignisse. Detailansichten öffnen die
zugehörigen Maschinen- und Prozessinformationen; die zentrale
Ausführungssteuerung bleibt oben sichtbar.

<a id="sec-keyboard"></a>

## Konsole, Tastatur und Touch

Der Tab **Konsole** enthält neben der Ausgabe ein fokussierbares Feld für
**Tastatureingabe** und 40 **Touch-Tasten** (A–Z, 0–9 sowie Leerzeichen,
Eingabe, Rücktaste und Tab). Das Feld ist absichtlich nicht editierbar:
Tasten erzeugen kein lokales Dokument, sondern Events für das simulierte
Keyboard-Gerät. Touch-Tasten verwenden denselben Eingabepfad und geben den
Fokus an das Feld zurück. Strg-, Alt- und Meta-Kombinationen bleiben als
Menü-Accelerator verfügbar; Enter und Leertaste schalten Haltepunkte weiter
um, solange das Eingabefeld nicht fokussiert ist.

Jedes Event erhält beim serialisierten Eingreifen die aktuelle **logische
CPU-Zeit**, niemals einen Wanduhr-Zeitstempel. Die Statuszeile zeigt die
Anzahl wartender Events und den Zeitstempel des nächsten Events. Das Tempo
der Ausführung ändert diese Zeit nicht.

Zum Ausprobieren lade dieses Assemblerprogramm, wechsle vor dem Start in den
Tab **Konsole**, klicke in das Eingabefeld und drücke **A** oder die
Touch-Taste **A**. Erst danach startest du das Programm:

```asm
section .text
start:
    mov eax, [0xF0003000]
    mov [0xF0001000], eax
    mov eax, 1
    mov [0xF0003018], eax
    mov eax, 1
    xor ebx, ebx
    int 0x80
```

Das Programm liest das wartende Zeichen, gibt es auf der Konsole aus und
bestätigt es über das Acknowledge-Register `0xF0003018`. Die Ausgabe muss
**A** sein; Touch und physische Tastatur liefern dasselbe Ergebnis.

<a id="sec-synchronization"></a>

## Synchronisation beobachten

Der Tab **Synchronisation** ist schreibgeschützt. Er zeigt Prozesszustände und
EIP-Werte, die 32-Bit-Wörter der User-Shared-Page mit ihren retenierten
Symbolnamen sowie die aktuelle logische Zeit. Die Beobachtung führt keine
Instruktionen aus, erhöht nicht die logische Zeit und füllt nicht den TLB.

Für Programme mit `syncProcessCount` und `syncWaitFor` zeigt der Tab zusätzlich
Wait-for-Kanten und meldet einen Deadlock-Zyklus. Für das Banker-Beispiel zeigt
er Available/Work, Maximum/Allocation/Need, Finish und die sichere Sequenz.
Die kanonischen Ladeprotokolle für mehrere Prozesse, Beobachtungsmetadaten und
erwarteten Endzustände stehen in der
[Beispielübersicht](../../examples/README.md) und in der
[SysC-Referenz zur Synchronisation](sysc-reference.md#sec-sysc-synchronization).

<a id="sec-status"></a>

## Status und Fehler

Die Statuszeile zeigt Ausführung und letzte Aktion. Fehler werden im Editor und
in lokalisierten Dialogen ausgegeben; technische Details bleiben dabei erhalten.

<a id="sec-sessions"></a>

## Sitzung speichern und laden

Speichere mit **Strg+S** und lade mit **Strg+O**. Die Endung `.sysomat` wird
bei Bedarf ergänzt. Beim Laden werden Maschinenstand, Projektdokumente,
installierte Module, Ereignis-History, Sprache und Theme wiederhergestellt.

Zurück zur [Übersicht](index.md) oder zu den [ersten Schritten](getting-started.md).
Die englische Fassung beginnt auf [user-interface-en.md](user-interface-en.md).
