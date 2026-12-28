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
