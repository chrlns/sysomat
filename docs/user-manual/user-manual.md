# Sys-O-Mat – Nutzerhandbuch

Dieses Handbuch beschreibt die aktuelle Ausbaustufe von Sys-O-Mat. Sys-O-Mat
ist ein interaktiver Simulator für Betriebssystem-Interna für die Lehre an der
HAW Hamburg. Die Oberfläche ist eine Swing-Desktopanwendung; sie benötigt
weder ein Konto noch eine Serverkomponente.

Die englische Fassung ist unter [user-manual-en.md](user-manual-en.md)
verfügbar. Die technischen Bezeichnungen von Registern, Instruktionen,
Fehlern und Seitentabellen bleiben in beiden Sprachen unverändert.

## Inhaltsverzeichnis

- [1. Installation und Start](#sec-installation)
- [2. Fenster, Menü und Sitzung](#sec-window)
- [3. Ausführung steuern](#sec-execution)
- [4. Ansichten](#sec-views)
- [5. Maschinenmodell Teneon T386-SX](#sec-machine)
- [6. Assembler-Referenz](#sec-assembler)
- [Einzelne Assemblerinstruktionen](#sec-instructions)
- [7. SysC-Referenz](#sec-sysc)
- [8. Beispiele](#sec-examples)
- [9. Grenzen dieser Ausbaustufe](#sec-limitations)
- [10. Export dieses Handbuchs](#sec-export)

<a id="sec-installation"></a>

## 1. Installation und Start

### Voraussetzungen

- JDK 21 oder neuer
- Maven 3.9 oder neuer
- eine grafische Desktopumgebung für die Swing-Oberfläche

### Bauen

Alle folgenden Befehle werden im Wurzelverzeichnis des Repositories
ausgeführt:

```sh
mvn -q verify
```

Der Build prüft alle vier Module und führt die Tests aus. Die Anwendung wird
als FAT-JAR im Modul `sysomat-dist` erzeugt.

### Starten

```sh
java -jar sysomat-dist/target/sysomat.jar
```

Ein neues Fenster mit dem Demoprogramm wird geöffnet. Das Demoprogramm
berechnet `10 + 20 - 5`, speichert das Ergebnis in der globalen Variable
`total` und springt anschließend immer wieder an den Anfang. Es gibt keine
Konsolenausgabe; die Register-, Speicher- und Ereignisansichten zeigen die
Ausführung dagegen Schritt für Schritt.

### Beispiele und ihre Endzustände prüfen

Die zwölf logischen Beispiele liegen unter [`examples/`](../../examples/).
Ihr erwartetes Verhalten und ihre Endzustände stehen in
[`examples/README.md`](../../examples/README.md). Alle Beispiele werden mit
folgendem Befehl Ende-zu-Ende geprüft:

```sh
mvn -q -pl sysomat-ui -am \
  -Dtest=ExamplesTest,SyscExamplesTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

Die Tests liegen im UI-Modul, weil der Kern und der Compiler in dieser
Ausbaustufe auch in Tests keinen Dateizugriff erlauben.

<a id="sec-window"></a>

## 2. Fenster, Menü und Sitzung

### Menü „Datei“ / File

| Aktion | Tastenkürzel | Wirkung |
|---|---|---|
| Neu / New | Strg+N | Ein neues Projekt und eine neue Maschine mit dem Demoprogramm beginnen. |
| Session laden… / Load session… | Strg+O | Eine gespeicherte `.sysomat`-Sitzung öffnen. |
| Session speichern… / Save session… | Strg+S | Maschinenzustand, Projektdokumente, installierte OS-Module, begrenzte Event-History, Sprache und Theme als `.sysomat` speichern. |
| Beenden / Exit | Strg+Q | Fenster schließen und den Ausführungs-Executor beenden. |

Beim Speichern wird die Endung `.sysomat` automatisch ergänzt, falls sie
fehlt. Beim Laden werden Maschinenzustand, der vollständige Projektbaum mit
Quelltexten, die ausgewählte Datei, installierte OS-Module, die begrenzte
Event-History und die Ansichtseinstellungen wiederhergestellt. Event-Einträge
behalten ihre Art, ihren Text, ihren logischen Zeitstempel, ihre
Fortlaufnummer und ihre Generation. Das Sitzungsformat verwendet Version 1
und speichert stabile Dokument-IDs sowie loader-lokale Installations-IDs.
Der Abschnitt zur Event-History ist Pflicht; Dateien ohne diesen Abschnitt
werden als fehlerhaft abgelehnt. Das gespeicherte Farbschema wird
wiederhergestellt. Ungültige oder fremde Dateien und abweichende Versionen
werden mit einer Fehlermeldung abgelehnt.

### Menü „Ansicht“ / View

- **Sprache / Language:** Deutsch oder Englisch; der Wechsel erfolgt zur
  Laufzeit ohne Neustart. Andere Systemsprachen fallen auf Englisch zurück.
- **Theme / Theme:** Workbench (beiger 1980er-Arbeitsplatz, Standard) oder Phosphor (dunkles grünes CRT-Farbschema); der Wechsel erfolgt zur Laufzeit ohne Neustart.

Register-, Flag-, Assembler-, Strategie- und Fehlernamen sind technische
Bezeichnungen und bleiben in beiden Sprachen unverändert.

### Menü „Hilfe“ / Help

**Nutzerhandbuch / User manual (F1)** öffnet das Handbuch in einem eigenen,
nicht modalen Swing-Fenster. Das Inhaltsverzeichnis und die Links zwischen
den Sprachfassungen sind dort ebenfalls bedienbar. **Über / About** zeigt die
Projektbeschreibung an.

<a id="sec-execution"></a>

## 3. Ausführung steuern

Die Schaltflächen über den Ansichten steuern die simulierte Maschine:

| Steuerung | Bedeutung |
|---|---|
| Schritt / Step | Eine Instruktion ausführen. Bei einer wartenden Maschine ohne ausstehenden Interrupt wird ein Leerlauftakt ausgeführt. |
| Mikroschritt / Microstep | Nur die Auswahl in der Ereignisliste durch die Ereignisse des letzten manuellen Schritts bewegen; keine weitere Instruktion und keine weitere logische Zeit. |
| Start / Run | Die Maschine mit dem eingestellten Tempo ausführen. |
| Pause / Pause | Die Ausführung anhalten. |
| Reset / Reset | Den letzten Session-Basisstand einschließlich Modulen wiederherstellen. Editor-Texte, Sprache, Theme und Haltepunkte bleiben erhalten. |
| Tempo | 1 bis 10.000 Instruktionen pro Sekunde, Standard 100. Das Tempo beeinflusst nur die Wanduhr-Taktung, nicht die logische Zeit. |

Der Status zeigt unter anderem **Läuft**, **Pausiert**, **Haltepunkt**,
**Gestoppt**, **Abgestürzt** und **Fehler**.

Ein Klick auf eine Zeile der Disassembly schaltet einen Haltepunkt an dieser
Instruktion ein oder aus. Alternativ kann die Zeile mit der Tastatur ausgewählt
und mit **Enter** oder **Leertaste** umgeschaltet werden. Haltepunkte werden vor
der Instruktion geprüft. Nach dem Fortsetzen wird die Instruktion am Haltepunkt
einmal ausgeführt.

**Reset-Semantik:** Reset stellt Maschine und installierte Modulkonfiguration
des zuletzt gespeicherten, geladenen oder erzeugten Sitzungsstands wieder her,
inklusive Rahmenpool und Timer-Zustand. Aktuelle Editor-Texte, Sprache, Theme
und Haltepunkte bleiben unverändert. **Neu** startet dagegen
mit einem frischen Projekt, Demoprogramm und ohne installierte Module.

**Neubau des Programms:** Wird ein Programm vor **Schritt/Start** neu gebaut,
werden die installierten Scheduler-, Seitenersatz- und Trap-Handler-Module aus
den bei der Installation gespeicherten Modulquellen neu gebaut und in die neue
Maschine installiert. Erst wenn alle Module erfolgreich installiert sind, wird
diese Maschinen- und Modulkonfiguration zum Reset-Basisstand. Schlägt der
Neuaufbau eines Moduls fehl, bleibt der bisherige Maschinen- und Modulstand
unverändert. Spätere Änderungen am editierbaren Modul-Dokument ersetzen nicht
die bereits installierte Modulquelle.

**Speicher-Konfiguration:** Eine andere Rahmenzahl wird als expliziter
Fresh-Rebuild aus retenierten Programmen übernommen. Installierte Gast-Module
werden aus ihren bei der Installation gespeicherten Quellen nach derselben
transaktionalen Regel wie beim Programm-Neubau erneut installiert: Erst wenn alle
Module erfolgreich sind, wird die neue Maschinen- und Modulkonfiguration zum
Reset-Basisstand; bei einem Fehler bleibt der bisherige Stand unverändert. Eigene
Timer-Einstellungen bleiben nicht erhalten. Die Rahmenzahl kann nur übernommen
werden, wenn retenierte Programme vorhanden sind.

<a id="sec-views"></a>

## 4. Ansichten

### Systemübersicht

Die Registerkarte **Systemübersicht** fasst CPU, Speicher, Prozesse,
Betriebssystemkomponenten und Geräte zusammen. Die Detail-Schaltflächen öffnen
die zugehörigen Ansichten; die Ausführungssteuerung bleibt zentral über den
Registerkarten erreichbar.

### Editor

Die Registerkarte **Editor** verbindet den Projektbaum mit dem Quelltexteditor.
**Dokument öffnen…** importiert UTF-8-Dateien mit den Endungen `.asm` und
`.sysc`; **Neues Dokument…** erzeugt ein Programm- oder OS-Moduldokument.
**Prüfen…** validiert das ausgewählte Dokument, ohne die Maschine zu verändern.
Schritt/Start übersetzt ein geändertes Programm automatisch; Moduldokumente
verwenden stattdessen **Modul installieren** und **Zurücksetzen**.

### Register und Flags

Der Tab **Register** zeigt `eax`, `ebx`, `ecx`, `edx`, `ebp`, `esp`, `eip`,
`eflags`, `cr0`, `cr2`, `cr3`, `idtr`, `ksp` und `cpl` in Hexadezimal und
Dezimal. Unter der Tabelle werden CF, ZF, SF, IF, OF und PG als schreibgeschützte
Anzeigen dargestellt.

![Register und Flags](images/de-overview.png)

### Hexdump

Der Tab **Hexdump** zeigt standardmäßig 512 Zeilen mit jeweils 16 Bytes ab der
Textadresse. Jede Zeile enthält die gewählte virtuelle oder physische Adresse,
die physische Adresse, Hex-Bytes und ASCII. Mit **Adressraum** (**Virtuell** oder
**Physisch**), der hexadezimalen **Adresse** und **Gehe zu** (auch **Enter**) kann
die Ansicht navigiert werden. **EIP folgen** stellt den virtuellen Modus wieder
her und folgt dem aktuellen `eip`. Nicht abgebildete Speicherbereiche werden mit
`--------` beziehungsweise `--` gekennzeichnet.

MMIO-Register von Timer, Konsole und Swap sind ebenfalls lesbar. Vollständige,
ausgerichtete 32-Bit-Register werden little-endian als Bytes dargestellt;
ungültige Byte-Zugriffe, nicht ausgerichtete Zugriffe sowie nicht vorhandene
Register werden als `--` angezeigt. Die Beobachtung verändert keinen Gerätestatus.

### Disassembly

Der Tab **Disassembly** zeigt standardmäßig 24 Instruktionsslots ab der
Textadresse und bietet dieselbe Adressnavigation und **EIP folgen**-Funktion.
`>` markiert den aktuellen `eip`, `B` einen Haltepunkt und `*` beides; diese
Marker und das Umschalten von Haltepunkten gelten nur im virtuellen Modus.
Im physischen Modus werden die Bytes an der physischen Adresse dekodiert.
Nicht abbildbare Bytes werden als `<unmapped>` oder `???` angezeigt. Ein
Linksklick auf eine Zeile oder **Enter**/**Leertaste** auf der mit der Tastatur
selektierten Zeile schaltet den Haltepunkt um.

![Disassembly](images/de-disassembly.png)

### Stack

Der Tab **Stack** zeigt 16 DWORDs ab dem aktuellen, auf 4 Byte ausgerichteten
`esp`. Die erste Zeile ist mit `>` markiert; jede Zeile enthält Adresse,
Hex-Wert und Dezimalwert. Der Stack wächst nach unten.

### Speicher-Labor

Der Tab **Speicher-Labor** enthält:

- eine Prozessauswahl mit PID und Zustand;
- Details zu CR3, Exit-Code, Fehlerursache und Java-Seitenfehlern;
- die Schaltfläche **TLB leeren / Flush TLB**;
- die schreibgeschützte, feste Java-Strategie **FIFO**;
- die Rahmenzahl und **Übernehmen/Reset / Apply/reset**;
- einen Baum der Seitenverzeichnis- und Seitentabelleneinträge;
- einen Bit-Editor für P, R/W, U/S, A, D und SW;
- eine TLB-Tabelle mit Kapazität, Treffern, Fehlzugriffen, Trefferquote,
  Flushes und Verdrängungen;
- einen Subtab **Seitenrahmen** neben **TLB** mit einem Rechteck pro physischem
  4-KiB-Rahmen, Details zu virtuellen Zuordnungen und PIDs, einer Swap-Tabelle
  sowie Page-in/Page-out-Markierungen mit logischer Zeit.

Der Java-Seitenersatz ist bewusst nur FIFO. LRU und Clock können als
SysC-`page_victim`-Module implementiert werden. Jede ungültige oder
fehlgeschlagene Gast-Entscheidung fällt auf FIFO zurück. Ältere Sessions
mit LRU oder Clock bleiben lesbar, arbeiten nach dem Wiederherstellen aber
mit FIFO weiter, nicht mit dem bisherigen Algorithmus.

Das Ändern von Bits ist eine manuelle Maschineneingriffsmöglichkeit. Ein
automatischer TLB-Flush erfolgt durch den Bit-Editor nicht; bei Bedarf muss
**TLB leeren** verwendet werden.

In **Seitenrahmen** zeigt ein Klick auf ein Rechteck Rahmennummer, physische
Adresse, Zustand und virtuelle Zuordnungen. Ein Tooltip enthält dieselben
Ownership-Informationen. Die erste Version kombiniert alle Adressräume; PID
und CR3 identifizieren den Eigentümer jeder Zuordnung. Geladene, freie und
reservierte/belegte Rahmen unterscheiden sich farblich. Die Kernel-Direktabbildung wird als Alias
ausgewiesen und nicht als Belegung gezählt, da sie designbedingt jeden
RAM-Rahmen aliasiert. Ausgelagerte Seiten besitzen keinen physischen Rahmen
und stehen deshalb in der separaten Swap-Tabelle mit PID, virtueller Adresse,
CR3 und Swap-Slot. Blaue und rote Rahmen markieren aktuelle Page-in- und
Page-out-Übertragungen; der Text über dem Raster hält die letzten Markierungen
mit logischen Zeitstempeln fest. Übertragungen des Java-Handlers werden exakt
gemeldet, Änderungen durch Gast-Handler zwischen gesperrten View-Aktualisierungen
beobachtet und können innerhalb eines Run-Batches zusammenfallen.

![Speicher-Labor](images/de-memory-lab.png)

### Seitenfehler

Der Tab **Seitenfehler** ist für Maschinen mit Rahmenpool gedacht. Er zeigt:

- globale Werte oder die Werte des ausgewählten Prozesses;
- das Working Set in Seiten und die Seitenfehlerrate pro 1.000 logische Ticks;
- ein konfigurierbares Fenster von 1 bis 1.000.000 Ticks (Standard 1.000);
- dieselbe schreibgeschützte, feste Java-Strategie FIFO;
- verworfene Ereignisse, falls der begrenzte Ereignis-/Stichprobenpuffer
  überschritten wird;
- **CSV exportieren…** und **PNG exportieren…** für die dargestellten Daten.

Die CSV-Datei enthält die logischen Zeitpunkte, PID/CR3, Working Set,
Fehlerzahl, Rate, Fenstergröße und verworfene Ereignisse. Der PNG-Export wird
mindestens 640×480 Pixel groß. Das Diagramm beschriftet Achsen, Einheiten und
Skalenwerte; ohne Daten bleibt ein beschrifteter Plot mit einem ausdrücklichen
Hinweistext sichtbar. Dichte zusammenhängende Serien werden als Linien ohne
Marker pro Stichprobe dargestellt; isolierte Marker werden mit
Abstandsbegrenzung und deterministischer Dichteminderung dargestellt, ohne
Markerband zu bilden. CSV bleibt die maßgebliche Darstellung jeder
Stichprobe. Legende,
Zeitwerte und Achsentitel passen sich der
Fenstergröße und dem aktiven Farbschema an. Live-Werte, CSV und PNG verwenden
dieselben Stichproben.

![Seitenfehler](images/de-page-fault.png)

### Konsole

Der Tab **Konsole** zeigt die vollständige, schreibgeschützte Ausgabe des
simulierten Konsolengeräts. Der Standard **Latin-1** bildet jedes Ausgabebyte
direkt auf ein Zeichen ab. Über **Zeichencodierung** kann stattdessen **UTF-8**
gewählt werden, damit mehrbyteige Sequenzen als ein Zeichen dargestellt
werden. Die Statuszeile zeigt Byte- und Zeichenzahl; bei leerer Ausgabe steht
dort **Keine Ausgabe**.

Der manuelle Weg zu einer bekannten Ausgabe ist:

1. Im **Editor** **Dokument öffnen…** wählen und `examples/01-hello.asm`
   importieren.
2. **Prüfen…** und anschließend **Start / Run** wählen. Das Programm gibt
   `Hello World` mit einem abschließenden Zeilenumbruch aus und endet mit
   `exit(0)`.
3. Den Tab **Konsole** öffnen. Die erwartete Ausgabe ist dort sichtbar; Reset
   und das Laden einer Session aktualisieren denselben View mit dem
   jeweiligen Maschinenzustand.

### Ereignisliste

Unter den Tabs steht die Ereignisliste. Der Filter **Art / Kind** unterscheidet
Alle, Register, Speicher lesend, Speicher schreibend, Zustand und Extern.
Der Textfilter ignoriert Groß-/Kleinschreibung. Die Liste ist auf 100.000
Ereignisse begrenzt; die Anzeige zeigt Anzahl und ausgewählte Details. Neue
sichtbare Ereignisse lassen die Liste automatisch zum aktuellen Ende scrollen,
sofern keine ältere Ereigniszeile ausgewählt ist. Eine explizite Auswahl bleibt
für den Mikroschritt sichtbar.

<a id="sec-machine"></a>

## 5. Maschinenmodell Teneon T386-SX

Teneon T386-SX ist ein vereinfachtes, am 80386 orientiertes Profil. Es hat keine
Segmentierung, kein GDT und keine Register `esi`/`edi`. Instruktionen sind
16 Byte lang und 16-Byte-ausgerichtet.

Die Prozessorfamilie ist **Teneon**. Modellnummern folgen historischen
Vorbildern; `-SX` kennzeichnet eine reduzierte/vereinfachte Variante und `-DX`
eine vollständige/realistische Variante. Teneon T386-SX ist eine Lehrmaschine,
kein originales Intel-Produkt.

### Register

| Register | Bedeutung |
|---|---|
| `eax`, `ebx`, `ecx`, `edx` | Allgemeine 32-Bit-Register; `al`, `bl`, `cl`, `dl` sind die Low-Bytes. |
| `ebp`, `esp` | Frame- und Stackpointer. |
| `eip` | Adresse der nächsten Instruktion. |
| `eflags` | CF (Bit 0), ZF (6), SF (7), IF (9), OF (11). |
| `cr0` | PG (Bit 31) schaltet Paging ein. |
| `cr2` | Fehleradresse eines Seitenfehlers. |
| `cr3` | Adresse des Seitenverzeichnisses; jedes Schreiben leert den TLB. |
| `idtr` | Basis der Interrupt Descriptor Table. |
| `ksp` | Kernel-Stackpointer für Ringwechsel. |
| `cpl` | Aktuelle Privilegienstufe: 0 oder 3. |

### Ringe und Privilegien

Ring 0 ist Kernelmodus, Ring 3 Benutzermodus. In Ring 3 sind `hlt`, `cli`,
`sti`, `iret`, `lidt`, `in`, `out` sowie Zugriffe auf `cr0`, `cr2`, `cr3` und
`ksp` privilegiert und lösen #GP aus. `int n` ist in Ring 3 nur erlaubt, wenn
der zugehörige Gate DPL 3 hat.

### Virtuelles Speicherlayout

| Adresse | Inhalt |
|---|---|
| `0x00400000` | `.text`, danach auf der nächsten Seitengrenze `.data`; Benutzerzugriff. |
| unterhalb `0xBFFFF000` | nach unten wachsender Benutzer-Stack. |
| ab `0xC0000000` | Direktabbildung des physischen RAM für Kernel-Code, Kernel-Stacks und Seitentabellen. |
| `0xC0001000` | Boot-Info-Seite mit Pool-, Swap- und Prozessinformationen. |
| `0xF0000000` | Timer (MMIO, Kernel). |
| `0xF0001000` | Konsole (MMIO, Benutzer). |
| `0xF0002000` | Swap-Gerät (MMIO, Kernel). |

Bei deaktiviertem Paging gilt virtuell = physisch ohne Seitenschutz.
Prozesse in Ring 3 laufen immer mit Paging.

### Paging und TLB

Paging verwendet zwei Ebenen mit 4-KiB-Seiten und 4-Byte-Einträgen. Bits:
P (0), R/W (1), U/S (2), A (5), D (6), Rahmenadresse (31–12). Eine ausgelagerte
Seite hat P=0, Bit 9 als Swap-Marker und Bits 31–12 als Swap-Slot. Ring 0
ignoriert das R/W-Bit. Der vollassoziative TLB hat standardmäßig 16 Einträge
mit FIFO-Ersatz und wird ausschließlich durch Schreiben von `cr3` oder den
manuellen Flush geleert.

### Geräte

Jedes Register ist über Port (`in`/`out`, nur Ring 0) und MMIO erreichbar;
Ring 3 erreicht nur die Konsole per MMIO. Alle Zugriffe sind 32 Bit.

| Gerät | Register | Port | MMIO |
|---|---|---|---|
| Timer | Reload | `0x40` | `0xF0000000` |
| Timer | Control, Bit 0 enable | `0x41` | `0xF0000004` |
| Timer | Restzähler, nur lesen | `0x42` | `0xF0000008` |
| Konsole | Daten | `0x60` | `0xF0001000` |
| Konsole | Status | `0x61` | `0xF0001004` |
| Swap | Slot | `0x70` | `0xF0002000` |
| Swap | physische Rahmenadresse | `0x71` | `0xF0002004` |
| Swap | Kommando: 1 einlesen, 2 auslagern | `0x72` | `0xF0002008` |
| Swap | Status | `0x73` | `0xF000200C` |

Syntax: `in eax, port` und `out port, eax`; `port` ist ein Sofortwert oder
`edx`.

### Syscalls

`int 0x80` verwendet die Nummer in `eax`, Argumente in `ebx`, `ecx` und das
Ergebnis in `eax`:

| Nr. | Syscall | Wirkung |
|---|---|---|
| 1 | `exit(code)` | Prozess wird beendet. |
| 2 | `write(addr, len)` | Ausgabe auf der Konsole. |
| 3 | `yield()` | Prozessor abgeben. |
| 4 | `sleep(ticks)` | Für `ticks` Timer-Interrupts blockieren. |

### Exceptions

| Vektor | Exception | Bedeutung |
|---|---|---|
| 0 | #DE | Division durch null oder Quotientenüberlauf. |
| 6 | #UD | Ungültige Instruktion oder Operandenkombination. |
| 8 | #DF | Fehlgeschlagene Exception-Zustellung oder ein Paging-Infrastrukturfehler der T386-SX. |
| 13 | #GP | Privilegierter Zugriff, ungültiger Gate-Zugriff, direkter unzulässiger physischer Zugriff mit PG=0 oder ungültige MMIO-Breite/-Ausrichtung. |
| 14 | #PF | Lesbarer Page-Table-Eintrag mit P=0 oder eine Seiten-Schutzverletzung. |

Exceptions sind präzise: Die auslösende Instruktion behält keine
Teiländerungen, `eip` zeigt auf sie und sie wird nach `iret` wiederholt.
Bei aktiviertem Paging lösen ein unlesbarer PDE/PTE, ein unlesbarer
CR3-/Tabellenzeiger (etwa außerhalb des RAM) oder ein présentes Mapping
auf ein nicht vorhandenes Ziel #DF mit Error Code 0 aus. Diese T386-SX-Regel ruft nicht den normalen
#PF-Handler auf und überschreibt `cr2` nicht. Direkte Zugriffe außerhalb
des RAM bei PG=0 bleiben #GP. Gerätebereiche haben Vorrang vor RAM: Ein
später registriertes Gerät kann eine zuvor nicht verfügbare Adresse gültig
machen.

<a id="sec-assembler"></a>

## 6. Assembler-Referenz

### Grundstruktur

```asm
section .text
start:
    mov eax, 2
    mov ebx, message
    mov ecx, 12
    int 0x80
    mov eax, 1
    xor ebx, ebx
    int 0x80
section .data
message:
    db 72, 101, 108, 108, 111, 32, 87, 111, 114, 108, 100, 10
```

Dies ist das geprüfte Beispiel `examples/01-hello.asm`. Es gibt
`Hello World` mit einem Zeilenumbruch aus und beendet den Prozess mit Code 0.
Kommentare beginnen mit `;`.

### Direktiven und Operanden

| Element | Bedeutung |
|---|---|
| `section .text` / `section .data` | Code- beziehungsweise Datensegment. |
| `Label:` | Symbolische Adresse. |
| `org` | Setzt den Location-Counter absolut. |
| `db` | 8-Bit-Werte. |
| `dw` | 16-Bit-Werte. |
| `dd` | 32-Bit-Werte. |
| `name equ expr` | Symbolische Konstante. |

Ausdrücke unterstützen Dezimal- und `0x`-Hex-Zahlen, Labels, `equ`-Konstanten
sowie `+`, `-`, `*`, `/`, Klammern und unäres Minus; keine Bitoperatoren.
Der Einstiegspunkt ist die Basis des ersten Segments, nicht automatisch das
Label `start`. Speicheroperanden sind `[disp]`, `[base]`, `[base+disp]` und
`[base+index*1|2|4+disp]`; das Basisregister muss innerhalb der Klammern
zuerst stehen. Sofortwerte sind 32 Bit. Operandenbreite ist 32 Bit;
8-Bit-Zugriffe nur über `movzx`/`movsx` beim Laden und
`mov [mem], al|bl|cl|dl` beim Speichern. Bei `movzx`/`movsx` sind 16-Bit-Speicherquellen gültig. Ein
`word`-Registeroperand wird zwar assembliert, löst in der CPU aber #UD aus;
für Registerquellen ist daher nur die 8-Bit-Form zu verwenden. Kerneladressen
wie `org 0xE0000000` werden als einzelnes Literal unterstützt.

### Instruktionstabelle

| Gruppe | Instruktionen und Hinweise |
|---|---|
| Transfer | `mov`, `movzx`, `movsx`, `lea`, `xchg`, `push`, `pop`. |
| Arithmetik | `add`, `sub`, `inc`, `dec`, `neg`, `imul` (zwei Operanden), `div`, `idiv`, `cdq`, `cmp`. `div`/`idiv` arbeiten auf `edx:eax`; #DE bei Division durch null oder Überlauf. |
| Logik | `and`, `or`, `xor`, `not`, `test`, `shl`, `shr`, `sar`. |
| Sprünge | `jmp`, `je`, `jne`, `jl`, `jg`, `jle`, `jge`, `ja`, `jae`, `jb`, `jbe`, `call`, `ret`. |
| System | `int`, `iret`, `hlt`, `cli`, `sti`, `lidt`, `in`, `out`, `nop`. |

`hlt` mit IF=1 wartet auf den nächsten Interrupt; mit IF=0 stoppt die
Maschine. Benutzerprogramme enden mit Syscall `exit`.

<a id="sec-instructions"></a>

### Einzelne Instruktionen

Die folgenden Tabellen beschreiben jede Instruktion einzeln. `rm` bezeichnet
ein Register- oder Speicheroperand, `r` ein Register und `m` einen
Speicheroperand. Sofern nicht anders angegeben, bleiben die Flags unverändert.
Ungültige Register- oder Operandenkombinationen lösen #UD aus; Zugriffe auf
Kontrollregister bleiben privilegiert.

#### Transfer und Stack

| Instruktion | Operanden und genaue Wirkung |
|---|---|
| `mov` (0x01/0x02) | `mov rm, r`, `mov r, rm`, `mov rm, imm32` oder `mov r, imm32` kopiert einen 32-Bit-Wert. `mov [mem], al` speichert das Low-Byte von `eax`; analog gelten `bl`, `cl` und `dl`; eine 8-Bit-Register-zu-Register-Bewegung existiert nicht. Zugriffe auf `cr0`, `cr2`, `cr3` und `ksp` sind in Ring 3 mit #GP verboten. |
| `movzx` (0x04) | `movzx r32, rm8` oder `movzx r32, m16` lädt die Quelle und erweitert sie mit Nullen auf 32 Bit. |
| `movsx` (0x05) | `movsx r32, rm8` oder `movsx r32, m16` lädt die Quelle und erweitert sie mit ihrem Vorzeichenbit auf 32 Bit. |
| `lea` (0x06) | `lea r32, m` berechnet nur die effektive Adresse des Speichers und schreibt sie in das Zielregister; es findet kein Speicherlesen statt. |
| `xchg` (0x07) | `xchg r32, r32` oder `xchg r32, m32` tauscht Register und Register beziehungsweise Register und Speicherinhalt. |
| `push` (0x08) | `push rm32` verringert `esp` um 4 und speichert den 32-Bit-Wert an der neuen Stackadresse. |
| `pop` (0x09) | `pop rm32` liest den 32-Bit-Wert von `esp`, erhöht `esp` um 4 und schreibt den Wert in das Ziel. |

#### Arithmetik

Für `add`, `sub` und `cmp` sind `rm, r`, `r, rm`, `rm, imm32` und
`r, imm32` zulässig. `cmp` berechnet wie `sub`, schreibt aber kein Ergebnis.

| Instruktion | Operanden und genaue Wirkung |
|---|---|
| `add` (0x10) | Addiert Quelle und Ziel; CF zeigt einen vorzeichenlosen Übertrag, OF einen vorzeichenbehafteten Überlauf, SF/ZF das Ergebnis. |
| `sub` (0x11) | Subtrahiert Quelle vom Ziel; CF zeigt einen vorzeichenlosen Borrow, OF einen vorzeichenbehafteten Überlauf, SF/ZF das Ergebnis. |
| `cmp` (0x12) | Vergleicht wie `sub`; CF, OF, SF und ZF werden gesetzt, das Ziel bleibt unverändert. |
| `inc` (0x17) | Erhöht einen Operanden um 1. CF bleibt unverändert; OF, SF und ZF werden wie bei `add` mit 1 gesetzt. |
| `dec` (0x18) | Vermindert einen Operanden um 1. CF bleibt unverändert; OF, SF und ZF werden wie bei `sub` mit 1 gesetzt. |
| `neg` (0x19) | Bildet das zweierkomplementäre Negative. CF ist 1 außer bei null, OF nur bei `0x80000000`; SF/ZF beschreiben das Ergebnis. |
| `imul` (0x1B) | `imul r, rm` multipliziert vorzeichenbehaftet und schreibt die unteren 32 Bit in `r`. CF/OF melden, ob das Produkt nicht in 32 Bit vorzeichenbehaftet passt; SF/ZF beschreiben das Ergebnis. |
| `div` (0x1C) | `div rm` dividiert das vorzeichenlose 64-Bit-Paar `edx:eax` durch den Operanden. Quotient kommt in `eax`, Rest in `edx`; Division durch null oder Quotientenüberlauf löst #DE aus. Flags bleiben unverändert. |
| `idiv` (0x1D) | `idiv rm` führt die vorzeichenbehaftete Division von `edx:eax` aus; Quotient in `eax`, Rest in `edx`. Division durch null oder Quotientenüberlauf löst #DE aus. Flags bleiben unverändert. |
| `cdq` (0x1E) | Setzt `edx` auf `0xFFFFFFFF`, wenn `eax` negativ ist, sonst auf 0; dadurch entsteht das vorzeichenbehaftete 64-Bit-Paar `edx:eax`. |

#### Logik und Shifts

Für `and`, `or`, `xor` und `test` gelten dieselben Operandenformen wie für
`add`. `test` setzt nur die Flags und schreibt kein Ergebnis.

| Instruktion | Operanden und genaue Wirkung |
|---|---|
| `and` (0x13) | Bitweise UND-Verknüpfung; schreibt das Ergebnis. CF und OF werden 0, SF/ZF beschreiben das Ergebnis. |
| `or` (0x14) | Bitweise ODER-Verknüpfung; schreibt das Ergebnis. CF und OF werden 0, SF/ZF beschreiben das Ergebnis. |
| `xor` (0x15) | Bitweise exklusives ODER; schreibt das Ergebnis. CF und OF werden 0, SF/ZF beschreiben das Ergebnis. |
| `not` (0x1A) | Bitweise Negation eines Operanden; alle Flags bleiben unverändert. |
| `test` (0x16) | Bitweise UND-Verknüpfung nur für Flags; CF und OF werden 0, SF/ZF beschreiben das Ergebnis, das Ziel bleibt unverändert. |
| `shl` (0x20) | `shl rm, imm8` oder `shl rm, cl` schiebt Bits nach links; freie Bits werden mit 0 aufgefüllt. |
| `shr` (0x21) | `shr rm, imm8` oder `shr rm, cl` schiebt Bits logisch nach rechts; freie Bits werden mit 0 aufgefüllt. |
| `sar` (0x22) | `sar rm, imm8` oder `sar rm, cl` schiebt Bits arithmetisch nach rechts; das Vorzeichenbit bleibt erhalten. |

Der Shift-Zähler wird auf 5 Bit maskiert (`count & 31`). Bei Zähler 0 bleiben
CF/OF unverändert und SF/ZF beschreiben den unveränderten Wert. Bei Zähler
größer 0 ist CF das zuletzt herausgeschobene Bit. OF ist bei `shl` für Zähler
1 `MSB(Ergebnis) XOR CF`, bei `shr` für Zähler 1 `MSB(Quelle) XOR
MSB(Ergebnis)`, bei `sar` für Zähler 1 immer 0; bei größerem Zähler ist OF
0. SF/ZF beschreiben das Shift-Ergebnis.

#### Sprünge, Call und Return

Ein Immediate-Ziel ist relativ zur Adresse der Folgeinstruktion; ein
Register- oder Speicherziel ist indirekt. Sprünge verändern keine Flags.

| Instruktion | Bedingung und Wirkung |
|---|---|
| `jmp` (0x30) | Springt immer zum Ziel. |
| `je` / `jz` (0x31) | Springt, wenn ZF = 1. |
| `jne` / `jnz` (0x32) | Springt, wenn ZF = 0. |
| `jl` (0x33) | Vorzeichenbehaftet kleiner: SF != OF. |
| `jg` (0x34) | Vorzeichenbehaftet größer: ZF = 0 und SF = OF. |
| `jle` (0x35) | Vorzeichenbehaftet kleiner oder gleich: ZF = 1 oder SF != OF. |
| `jge` (0x36) | Vorzeichenbehaftet größer oder gleich: SF = OF. |
| `ja` (0x37) | Vorzeichenlos größer: CF = 0 und ZF = 0. |
| `jae` / `jnb` (0x38) | Vorzeichenlos größer oder gleich: CF = 0. |
| `jb` / `jc` (0x39) | Vorzeichenlos kleiner: CF = 1. |
| `jbe` (0x3A) | Vorzeichenlos kleiner oder gleich: CF = 1 oder ZF = 1. |
| `call` (0x40) | Legt die Adresse der Folgeinstruktion auf den Stack und springt zum Ziel. |
| `ret` (0x41) | Liest die Rücksprungadresse von `esp`, erhöht `esp` um 4 und setzt `eip` darauf. |

#### System

| Instruktion | Operanden und genaue Wirkung |
|---|---|
| `int` (0x50) | `int n` ruft Vektor `n` (niedriges Byte) über IDT oder Java-Registrierung auf. In Ring 3 muss das Gate DPL 3 haben; bei Eintritt wird IF gelöscht und ein Trap-Frame erzeugt. |
| `iret` (0x51) | Privilegiert; stellt `eip`, `eflags` und CPL aus dem Trap-Frame wieder her und bei Ringrückkehr auch `esp`. Ein ungültiger Code-Selektor löst #GP aus. Bei einem Same-Ring-Return bleibt ein vorhandenes Fehlercode-Wort auf dem Stack. |
| `hlt` (0x52) | Privilegiert; mit IF = 1 wartet die CPU auf den nächsten Interrupt, mit IF = 0 stoppt sie die Maschine. |
| `cli` (0x53) | Privilegiert; löscht IF und sperrt damit externe Interrupts. |
| `sti` (0x54) | Privilegiert; setzt IF und erlaubt externe Interrupts zwischen Instruktionen. |
| `lidt` (0x55) | Privilegiert; `lidt m` liest den Speicheroperand direkt als Basis der IDT in `idtr`. Ein Registeroperand löst #UD aus. |
| `in` (0x56) | `in eax, port` liest ein 32-Bit-Geräteregister in `eax`; der Port ist ein Sofortwert oder `edx` und wird auf 8 Bit maskiert. Unbekannte Ports liefern 0. Privilegiert. |
| `out` (0x57) | `out port, eax` schreibt `eax` in ein 32-Bit-Geräteregister; Portwahl wie bei `in`. Unbekannte Ports werden ignoriert. Privilegiert. |
| `nop` (0x00) | Keine Operation außer dem Erhöhen von `eip` um eine Instruktionslänge. |

### Aufrufkonvention

Argumente werden von rechts nach links auf den Stack gelegt, der Aufrufer
räumt sie ab, das Ergebnis steht in `eax`, und `ebx` sowie `ebp` werden von
der aufgerufenen Funktion gesichert. Das geprüfte Beispiel
`examples/03-function-call.asm` zeigt einen Stackparameter und `exit(42)`.

<a id="sec-sysc"></a>

## 7. SysC-Referenz

SysC ist die Lernsprache der aktuellen Stufe 1. Der Compiler erzeugt
kommentierten Assembler; erzeugte Assembler-Instruktionen sind über einen
`; sysc <Zeile>`-Kommentar auf die Quellzeile zurückführbar. Zeilen aus
`asm`-Blöcken werden unverändert übernommen und haben diese Zuordnung nicht.

### Typen und Deklarationen

| Typ | Bedeutung |
|---|---|
| `int` | 32 Bit mit Vorzeichen. |
| `char` | 8 Bit; intern belegt es einen 4-Byte-Slot. |
| `u32` | Streng vorzeichenlos, 32 Bit. |
| `void` | Nur als Rückgabetyp. |
| `char*`, `int*`, `u32*`, `struct Name*` | 32-Bit-Zeiger. |
| `int a[n]`, `char a[n]`, `u32 a[n]` | Eindimensionale Arrays. |
| `struct Name` | Benanntes Struct mit skalaren oder Zeiger-Feldern. |

Globale und lokale Variablen, Funktionen, Parameter und Rückgaben sind
unterstützt. Nicht unterstützt sind `float`, verschachtelte Struct-Felder,
Array-Felder und Struct-Methoden. Struct-Werte selbst können nicht
zugewiesen, initialisiert, zurückgegeben oder als Parameter übergeben werden;
Zeiger und Arrays auf Structs sind möglich. Lokale Variablen werden nicht
mit null initialisiert. Globale Initialisierer müssen Konstanten sein;
`&global` und `&array` sowie Array-Initialisierer sind nicht erlaubt.

### Kontrollfluss und Operatoren

Unterstützt werden `if`/`else`, `while`, `for` (auch mit Deklaration im
Initialisierer), `return`, Blöcke, Funktions- und Ausdrucksaufrufe sowie
Zuweisung. Die Operatorpriorität von niedrig nach hoch ist:

| Stufe | Operatoren |
|---|---|
| Zuweisung | `=` (rechtsassoziativ) |
| Logik | `||`, `&&` (Kurzschlussauswertung) |
| Bit | `|`, `^`, `&` |
| Vergleich | `==`, `!=`, `<`, `>`, `<=`, `>=` |
| Addition | `+`, `-` |
| Multiplikation | `*`, `/`, `%` |
| Unär | `!`, `-`, `~`, `*`, `&` |
| Index/Zugriff | `[expr]`, `.field`, Funktionsaufruf |

Zeigervergleiche `<`, `<=`, `>`, `>=` sind vorzeichenlos. Bei `int` und `char`
sind Division und Rest vorzeichenbehaftet; bei `u32` sind sie vorzeichenlos.
Division durch null löst #DE aus. `u32` mischt nicht mit `int` oder `char` in
Arithmetik oder Vergleichen. Ein ganzzahliges Literal neben einem `u32`-Operanden
wird dort als `u32` behandelt; direkte Literale bleiben für Zuweisungen,
Argumente und Rückgaben zulässig. `u32`-Indizes und Zeiger-Offsets sind
nicht erlaubt. Literale sind dezimal; Hex-Zahlen sind nur innerhalb von
`asm`-Blöcken vorgesehen.

### Zeiger, Arrays und Strings

Zeiger sind 32-Bit-Adressen. `p + n` und `p - n` skalieren mit der
Elementgröße; `p - q` liefert die Differenz in Elementen. Ein Arrayname
verweist auf sein erstes Element. Konstante Indexgrenzen werden geprüft;
nicht konstante Indizes werden zur Laufzeit nicht geprüft. String-Literale
sind NUL-terminierte `char*`-Werte im Datensegment. Es gibt keine Escape-
Sequenzen und keine Quellkommentare in SysC.

Struct-Felder werden mit `.` angesprochen, bei einem Zeiger mit
`(*p).field`. Felder haben eine natürliche Ausrichtung; der Struct hat
einschließlich tail padding eine einheitliche Größe. Globale Structs und
Struct-Arrays werden mit null gefüllt, lokale Structs nicht. Verschachtelte
Structs, Array-Felder, Struct-Methoden und `->` sind nicht Teil dieser Stufe. Die Byte-Größe von
Struct-Arrays muss in die vorzeichenbehaftete 32-Bit-Speicherberechnung des
Generators passen.

### Funktionen und Kernel-Attribute

Eine Benutzeranwendung benötigt `int main()` ohne Parameter. Der Generator
legt `_start` an, ruft `main` auf und führt danach `exit` mit dem
Rückgabewert aus. Argumente werden von rechts nach links übergeben, der
Aufrufer räumt ab, das Ergebnis kommt in `eax` zurück; `ebx` und `ebp` bleiben
gesichert.

In Kernelmodulen stehen `__kernel` für Ring-0-Funktionen und
`__interrupt(n)` für IDT-Handler zur Verfügung. Handler müssen `void` sein,
keine Parameter haben und einen Vektor von 0 bis 255 verwenden; jeder Vektor
darf nur einmal belegt werden. Kernelmodule werden ohne `_start` erzeugt. Die
Details stehen in [`sysc-codegen.md`](../sysc-codegen.md) und
[`upcalls.md`](../upcalls.md).

Im Swing-Editor wählst du ein editierbares Trap-Handler-Dokument und
klickst auf **Modul installieren**. SysC-Handler verwenden
`__interrupt(n)`. Assembler-Handler deklarieren ein Label
`interrupt_<Vektor>:` in `.text` (zum Beispiel `interrupt_32:`;
dezimale und `0x`-hexadezimale Vektoren sind erlaubt); der Stub für ein
neues Dokument enthält `interrupt_14:`. Vektor `0x80` wird mit DPL 3
installiert, damit `int 0x80` aus Ring 3 funktioniert; alle anderen
Vektoren verwenden DPL 0. **Zurücksetzen** löscht die installierten
Gast-Gates, stellt die Java-Handler wieder her und gibt das Modul frei.

Für alle OS-Modultypen gilt: Der Loader weist jeder Installation einen
eigenen Seitenbereich zwischen `0xE0000000` und `0xEFFFFFFF` zu. Der
Assembler merkt sich absolute 32-Bit-Adressreferenzen; relative Sprünge mit
adresswertigen Zielen und numerische Konstanten bleiben bei der Verschiebung
unverändert. Numerische oder nicht sicher verschiebbare Sprungziele,
doppelte oder überlappende Relocations sowie nicht linear verschiebbare
`equ`-Adressausdrücke werden vor der Installation abgelehnt. Module
verschiedener Komponenten können deshalb gleichzeitig aktiv sein. Beim
Ersetzen wird das neue Modul zuerst vollständig geladen und aktiviert; erst
danach wird das vorherige Modul derselben Komponente entmappt und seine
Rahmen werden wiederverwendbar. Schlägt die Installation fehl, bleibt das
bisherige Modul aktiv. Das Entladen wird abgelehnt, wenn ein aktueller oder
gespeicherter `eip` – auch über einen Alias im direkten Kernel-Mapping – auf
einen freizugebenden Rahmen zeigt oder wenn Mappings, deren Zugriffsrechte
oder Prozessverknüpfungen verändert wurden. Haltepunkte sind rohe virtuelle
Adressen und werden nicht automatisch mitverschoben. Die zentrale
**Reset**-Funktion stellt dagegen weiterhin den letzten Session-Basisstand
einschließlich der Module wieder her. Bei alten Snapshots ohne
Modul-Besitzmetadaten bleiben nicht mehr zuordenbare Rahmen aus
Sicherheitsgründen reserviert.

### `asm`-Blöcke

```c
int table[3072];
int main() {
  table[0] = 11;
  table[1024] = 22;
  table[2048] = 33;
  if (table[0] == 11) {
    asm {
      mov eax, 79
      mov [0xF0001000], eax
    }
  } else {
    asm {
      mov eax, 88
      mov [0xF0001000], eax
    }
  }
  return 0;
}
```

Dies ist das geprüfte Beispiel `examples/10-replacement-user.sysc`. Die
`asm`-Zeilen werden unverändert an den Assembler weitergegeben. Globale
Variablen sind per Name zugänglich, lokale nicht. Der Block ermöglicht auch
Syscalls, Gerätezugriffe und MMIO.

<a id="sec-examples"></a>

## 8. Beispiele

Die Beispiele decken Hello World, Schleifen, Funktionsaufruf, Seitenfehler,
Working Set, TLB, Timer, Kontextwechsel, Round Robin, Seitenersatz,
Page-Fault-Handler, Structs/`u32` und einen Ring-3-Zugriffskonflikt ab. Die vollständige
zweisprachige Tabelle mit Dateien, Konfiguration und erwarteten Endzuständen
steht in [`examples/README.md`](../../examples/README.md).

<a id="sec-limitations"></a>

## 9. Grenzen dieser Ausbaustufe

- Der Stack ist eine feste Leseansicht ohne Adressnavigation. Hexdump und
  Disassembly bieten virtuelle und physische Adressnavigation; manuelle
  Änderungen an Seitentabellenbits sind im Speicher-Labor möglich.
- Die Seitenfehlerstatistik beschreibt den Java-Handler; ein Gast-Handler
  `__interrupt(14)` umgeht diese Zähler.
- Eine andere Rahmenzahl startet eine frische Maschine und entfernt
  installierte Gast-Module sowie eigene Timer-Einstellungen. Die zentrale
  Reset-Funktion stellt dagegen den letzten Session-Basisstand inklusive
  Modulen wieder her.

<a id="sec-export"></a>

## 10. Export dieses Handbuchs

Neben dieser Markdown-Fassung stehen eigenständige HTML-Dokumente mit
eingebetteten Bildern bereit:

- Deutsch: [user-manual.html](user-manual.html)
- Englisch: [user-manual-en.html](user-manual-en.html)

Die HTML-Dateien können im Browser geöffnet, gedruckt und über den
Druckdialog als PDF exportiert werden. Zum erneuten Erzeugen der HTML-Dateien
aus den Markdown-Quellen:

```sh
python3 docs/user-manual/export-user-manual.py
```
