# SysC-Referenz

<a id="sec-sysc-overview"></a>

## 1. Zweck und Übersetzungsmodell

SysC ist die kleine, freistehende Lernsprache von Sys-O-Mat in Stufe 1. Sie ist
absichtlich keine vollständige C-Implementierung. Eine Quelldatei wird geparst
und semantisch geprüft, in Teneon-T386-SX-Assembler übersetzt, assembliert und
in die simulierte Maschine geladen. Benutzerprogramme und Kernelmodule verwenden
dieselbe Sprache, aber unterschiedliche Übersetzungsmodi.

Erzeugte Instruktionen haben eine feste Länge von 16 Byte und sind an
16-Byte-Grenzen ausgerichtet. Erzeugte Instruktionszeilen tragen einen `; sysc <Zeile>`-Kommentar
mit der 1-basierten Quellzeile. Zeilen innerhalb eines `asm`-Blocks werden unverändert
übernommen und erhalten diese erzeugte Quellzuordnung nicht.

Ein minimales Benutzerprogramm ist:

```c
int main() {
  return 42;
}
```

Sein erzeugter Einstieg und Funktionsrumpf haben diese Form:

```asm
section .text
_start:
    call main
    mov ebx, eax    ; exit code from main
    mov eax, 1      ; syscall exit
    int 0x80
    hlt
main:
    push ebp    ; sysc 1
    mov ebp, esp    ; sysc 1
    mov eax, 42    ; sysc 2
    mov esp, ebp    ; sysc 2
    pop ebp    ; sysc 2
    ret    ; sysc 2
    mov esp, ebp    ; sysc 1
    pop ebp    ; sysc 1
    ret    ; sysc 1
```

Der Generator erzeugt einen Epilog an jedem `return` und noch einmal für den
Fall-through. `_start` ruft `main` auf, übergibt dessen Ergebnis als Exit-Code,
ruft Syscall 1 (`exit`) auf und stoppt mit `hlt`. Kernelmodule erhalten keinen
`_start`-Einstieg und benötigen kein `main`.

<a id="sec-sysc-source"></a>

## 2. Quelltext und Literale

Bezeichner beginnen mit einem Buchstaben oder `_` und bestehen anschließend aus
Buchstaben, Ziffern oder `_`. Die reservierten Wörter sind `int`, `char`, `u32`,
`void`, `struct`, `if`, `else`, `while`, `for`, `return`, `asm`, `__kernel`,
`__interrupt` und `__shared`. Leerraum trennt Token; Deklarationen, Ausdrucksanweisungen und
`return`-Anweisungen enden mit `;`. Zeichen- und Stringliterale dürfen nicht
über eine Quellzeile hinausgehen.

- Ganzzahlige Literale sind dezimal und reichen von 0 bis 4294967295. Ein
  negativer Wert wird mit unärem `-` geschrieben, nicht als Teil des Literals.
  Hexadezimale Literale gibt es nur als rohen Assemblertext in `asm`-Blöcken.
  Führende Nullen bedeuten nicht Oktal, und C-Suffixe wie `U` oder `L` werden
  nicht unterstützt. `true`, `false` und `nullptr` sind keine eingebauten
  Literale.
- Ein Zeichenliteral enthält genau ein Zeichen, zum Beispiel `'A'`. Sein Wert
  liegt im Bereich 0 bis 255.
- Ein Stringliteral ist eine Zeichenfolge in doppelten Anführungszeichen. Es
  erzeugt eine NUL-terminierte Bytefolge und hat den Typ `char*`.
- SysC hat keine C-artigen Quellkommentare und keine C-artige Verarbeitung von
  Escape-Sequenzen. Insbesondere wird `\n` nicht als Newline-Escape interpretiert.
  Verwende einen passenden Zeichenwert oder rohen Assembler, wenn ein bestimmtes
  Byte benötigt wird.

Dieses Beispiel verwendet alle drei Literalformen:

```c
int main() {
  int decimal = 42;
  char letter = 'A';
  char* text = "Hi";
  return decimal + letter + text[1];
}
```

Repräsentative erzeugte Operationen und Daten sind:

```asm
mov eax, 42
mov eax, 65
mov eax, .Str1
.Str1:
    db 72, 105, 0
```

Frame-Einrichtung, Ladeoperationen und die genauen Labelnummern hängen vom
vollständigen Programm ab. Wichtige Zuordnungen sind Dezimal-/Zeichenwerte zu
`mov eax, value`, Stringadressen zu einem Datenlabel und Stringinhalte zu
`db`-Bytes gefolgt von null.

<a id="sec-sysc-types"></a>

## 3. Typen und Deklarationen

| Typ oder Deklarationsform | Bedeutung und Darstellung |
|---|---|
| `int` | Vorzeichenbehafteter 32-Bit-Wert; Arithmetik und Vergleiche sind vorzeichenbehaftet, sofern keine Zeigerregel gilt. |
| `char` | Vorzeichenloser 8-Bit-Wert von 0 bis 255; ein Skalar belegt einen 4-Byte-Slot, aber Lade- und Speicherzugriffe verwenden das niedrige Byte. |
| `u32` | Eigener strenger vorzeichenloser 32-Bit-Typ; Arithmetik, Division, Rest und relationale Vergleiche sind vorzeichenlos. |
| `void` | Nur Rückgabetyp von Funktionen; kein Variablenwert und nicht als Ausdruckswert verwendbar. |
| `T*` | Ein 32-Bit-Zeiger auf `T`; Zeigerzuweisungen und -vergleiche benötigen kompatible Elementtypen. |
| `T[n]` | Ein eindimensionales Array mit positiver dezimaler Elementzahl; der Name zerfällt in Ausdrücken zu einem Zeiger auf das erste Element. |
| `struct Name` | Eine benannte Struct-Deklaration mit skalaren oder Zeiger-Feldern und deterministischem Layout. |

`char` und `int` sind in Arithmetik, Zuweisung, Argumenten und Rückgaben
miteinander vertauschbar. `u32` mischt nicht implizit mit `int` oder `char`.
Zeiger konvertieren nicht implizit zu oder von Ganzzahlen. Bedingungen
akzeptieren skalare numerische oder Zeigerwerte; null ist falsch und jeder
Wert ungleich null ist wahr.

Arithmetik zwischen `char` und `int` ergibt `int`. Die Zuweisung einer
`int`-Variable an `char` speichert das niedrige Byte; nur konstante Zuweisungen
werden auf ihren Wertebereich geprüft. Auf ISA-Ebene verwenden Byte-Ladezugriffe
`movzx` oder `movsx`, Byte-Stores verwenden `mov [mem], al|bl|cl|dl`, und es
gibt keine allgemeine 8-Bit-Register-zu-Register-Bewegung. Geräteregister
verwenden ausgerichtete 32-Bit-Zugriffe.

Globale und lokale Deklarationen werden unterstützt, einschließlich verschachtelter
lexikalischer Gültigkeitsbereiche. Ein lokaler Initialisierer wird ausgewertet,
bevor der neue Name in den Gültigkeitsbereich aufgenommen wird. In
`int x = x;` bezieht sich der Initialisierer daher auf ein äußeres `x`, falls
eines existiert.

```c
int global = 3;
char* message = "Hi";
int main() {
  int local = global;
  char c = 'A';
  u32 mask = 4294967295;
  int values[3];
  return local + c;
}
```

Globale Skalardaten werden in `.data` ausgegeben; eine nicht initialisierte
globale Variable wird mit null gefüllt. Ein String-Initialisierer speichert die
Adresse seines Literals, etwa `dd .Str1`. Lokale Skalare erhalten Frame-Slots,
und ein Initialisierer erzeugt einen Store wie `mov [ebp-4], eax`. Lokale
Variablen werden nicht mit null initialisiert. Array-Deklarationen reservieren
ihre Element-Slots, erzeugen aber keine Initialisierungs-Stores.

Globale Initialisierer sind absichtlich auf ein Zahlenliteral, ein Zeichenliteral,
ein Stringliteral für `char*` oder ein negiertes Zahlenliteral beschränkt.
Ausdrücke wie `1 + 2` oder eine Variablenreferenz werden abgelehnt, auch wenn
sie in manchen C-Implementierungen konstant wären. Array-Initialisierer und
Whole-Struct-Initialisierer werden abgelehnt. Adressoperator-Ausdrücke werden
als globale Initialisierer nicht akzeptiert. Konstante Zuweisungen an `char`
müssen in 0 bis 255 passen; konstante Zuweisungen an `u32` müssen in 0 bis
4294967295 passen.

<a id="sec-sysc-structs"></a>

## 4. Structs und Feldzugriff

Ein Struct-Tag muss vor seiner Verwendung deklariert werden. Die Deklaration
benötigt mindestens ein Feld und ein abschließendes Semikolon. Felder dürfen
Skalare oder Zeiger sein; `void`-Felder, Array-Felder und verschachtelte
Struct-Werte werden abgelehnt.

```c
struct Pair {
  char tag;
  int value;
};

struct Pair pair;
struct Pair pairs[2];

int main() {
  struct Pair local;
  struct Pair* p = &pair;
  pair.tag = 7;
  pair.value = 40;
  (*p).value = (*p).value + 2;
  pairs[1].value = 9;
  local.value = 1;
  return (*p).value + pairs[1].value + local.value;
}
```

Für diese Deklaration hat `tag` den Offset 0, `value` den Offset 4, die
Gesamtgröße 8 Byte und die Ausrichtung 4 Byte. Felder werden auf ihre eigene
Größe ausgerichtet und der vollständige Struct auf die größte Feldausrichtung
einschließlich Tail Padding. Dies ist eine SysC-Layoutregel, keine Zusage binärer
Kompatibilität mit einer C-ABI der Plattform.

Der Feldzugriff verwendet `.` für einen Struct-Wert und `(*p).field` für einen
Struct-Zeiger. Der Generator berechnet die Feldadresse als Struct-Basis plus
Byte-Offset. Repräsentative Instruktionen sind:

```asm
add eax, 4
mov eax, [eax]
movzx eax, byte [eax]
mov [eax], ecx
mov [eax], cl
```

Die 32-Bit-Lade- und Speicherformen gelten für `int`-, `u32`- und Zeiger-Felder.
`char`-Felder verwenden `movzx` beim Laden und einen Low-Byte-Store. Globale
Structs und Struct-Arrays werden einschließlich Padding mit null gefüllt; lokale
Structs werden nicht initialisiert.

Arrays von Structs skalieren mit der vollständigen Struct-Größe einschließlich
Tail Padding. Bei einem Struct mit fünf Byte verwendet der Generator eine
Multiplikation statt einer Shift-Operation:

```c
struct Bytes {
  char a;
  char b;
  char c;
  char d;
  char e;
};
struct Bytes values[2];
int main() {
  values[1].e = 9;
  return values[1].e;
}
```

```asm
mov edx, 5
imul ecx, edx
```

Die folgenden Struct-Operationen gehören nicht zu Stufe 1: Whole-Struct-Zuweisung,
Initialisierung, Ausdrücke, Funktionsparameter und Rückgabewerte; Struct-Methoden;
verschachtelte Struct-Werte; Array-Felder; und der C-Operator `->`. Zeiger und
eindimensionale Arrays auf Structs werden unterstützt. Die Byte-Größe von
Struct-Arrays muss in die vorzeichenbehaftete 32-Bit-Speicherberechnung des
Generators passen.

<a id="sec-sysc-expressions"></a>

## 5. Ausdrücke und Operatoren

Die Prioritätsstufen von niedrig nach hoch sind:

| Stufe | Operatoren und Assoziativität |
|---|---|
| Zuweisung | `=`; rechtsassoziativ |
| Logisches ODER | `||` |
| Logisches UND | `&&` |
| Bitweises ODER | `|` |
| Bitweises XOR | `^` |
| Bitweises UND | `&` |
| Gleichheit | `==`, `!=` |
| Relation | `<`, `>`, `<=`, `>=` |
| Addition | `+`, `-` |
| Multiplikation | `*`, `/`, `%` |
| Unär | `!`, `-`, `~`, `*`, `&` |
| Postfix und primär | `[expr]`, `.field`, Funktionsaufrufe, Literale, Namen und Klammern |

Zuweisungsziele sind Variablen, indizierte Elemente, dereferenzierte Zeiger und
Struct-Felder. Arrays und ganze Structs sind keine Zuweisungsziele. Eine als
Ausdruck verwendete Zuweisung liefert den zugewiesenen Wert.

```c
int main() {
  int a = 7;
  int b = 3;
  int x = a + b * 2;
  x = x - 1;
  x = (x & 6) | 1;
  x = x ^ 3;
  x = ~x;
  int quotient = a / b;
  int remainder = a % b;
  if (a > b && b != 0 || !a) {
    x = -x;
  }
  if (a <= b || a >= b || a == b) {
    x = x + quotient + remainder;
  }
  return x;
}
```

Die erzeugten Zuordnungen sind systematisch:

| Konstrukt | Erzeugtes Assembler-Verhalten |
|---|---|
| `+`, `-`, `*` | `add eax, ecx`, `sub eax, ecx` oder `imul eax, ecx`. |
| Vorzeichenbehaftetes `/`, `%` | `cdq` gefolgt von `idiv ecx`; der Rest wird von `edx` nach `eax` bewegt. |
| Vorzeichenloses `/`, `%` | `xor edx, edx` gefolgt von `div ecx`; der Rest wird von `edx` nach `eax` bewegt. |
| `&`, `|`, `^`, `~` | `and`, `or`, `xor` oder `not` auf den ausgewerteten Operanden. |
| `==`, `!=`, `<`, `<=`, `>`, `>=` | `cmp` plus bedingte Sprünge und `mov eax, 0` / `mov eax, 1`; es gibt keine `setcc`-Instruktion. |
| `&&`, `||` | Label-Sprünge implementieren Kurzschlussauswertung; der rechte Operand wird nicht ausgewertet, wenn das Ergebnis bereits feststeht. |
| `!` | `test eax, eax` und ein bedingter Sprung erzeugen 0 oder 1. |
| Unäres `-` | `neg eax`; für `u32` wird es abgelehnt. |
| Unäres `*` | Ein 32-Bit-Ladezugriff oder `movzx eax, byte [eax]` für ein `char`-Element. |
| Unäres `&` | `lea` für eine Frame-Adresse oder ein Datenlabel für eine globale Variable; `&*p` ist einfach `p`. |

Bei binären Operationen wird der linke Operand in `eax` ausgewertet und gepusht,
der rechte Operand ausgewertet und nach `ecx` kopiert, und der linke Operand vor
der Operation zurückgepoppt. Division durch null oder Quotientenüberlauf löst
#DE auf der simulierten Maschine aus.

Der strikte vorzeichenlose Typ hat absichtlich andere Mischungsregeln als C:

```c
int main() {
  u32 a = 4294967295;
  u32 b = 2;
  u32 q = a / b;
  u32 r = a % b;
  u32 wrapped = a + 1;
  if (q != 2147483647 || r != 1 || wrapped != 0) {
    return 1;
  }
  return 0;
}
```

Hier werden `div` und vorzeichenlose bedingte Sprünge erzeugt, und `a + 1`
überläuft in 32 Bit zu null. Ein direktes ganzzahliges Literal neben einem
`u32`-Operanden wird in Arithmetik und Vergleichen als `u32` behandelt. Direkte
Literale bleiben für Zuweisungen, Argumente und Rückgaben zulässig, wenn ihr
Wert passt. Eine `u32`-Variable darf nicht mit einer `int`- oder `char`-Variable
gemischt werden, unäres `-` wird für `u32` abgelehnt, und `u32`-Indizes und
Zeiger-Offsets werden abgelehnt. `u32`-Arrays, -Zeiger, -Parameter und
-Rückgabewerte verwenden die gewöhnliche 4-Byte-Darstellung.

<a id="sec-sysc-control"></a>

## 6. Anweisungen und Kontrollfluss

Blöcke, leere Anweisungen, Ausdrucksanweisungen, lokale Deklarationen, `if` mit
optionalem `else`, `while`, `for` und `return` werden unterstützt. Ein
`for`-Initialisierer darf eine Ausdrucksanweisung oder eine lokale Deklaration
sein; Bedingung und Schritt sind optional.

```c
int main() {
  int sum = 0;
  for (int i = 0; i < 3; i = i + 1) {
    sum = sum + i;
  }
  while (sum > 0) {
    sum = sum - 1;
    if (sum == 1) {
      return sum;
    } else {
      sum = sum - 1;
    }
  }
  ;
  return 0;
}
```

Bedingungen werden in `eax` ausgewertet, gefolgt von `test eax, eax` und
bedingten Labels. Eine `while`-Schleife springt nach dem Rumpf zur Bedingung
zurück. Eine `for`-Schleife erzeugt ihren Initialisierer einmal, prüft die
Bedingung vor jeder Iteration und erzeugt den Schritt nach dem Rumpf.
Repräsentative Kontrollinstruktionen sind:

```asm
test eax, eax
jz .Lend
jmp .Ltop
```

Eine wertliefernde Funktion benötigt mindestens ein `return` mit Wert; eine
`void`-Funktion verwendet nacktes `return;` und darf keinen Wert zurückgeben.
Der Analyzer prüft das Vorhandensein einer Wertrückgabe, nicht alle möglichen
Kontrollflusspfade. Return erzeugt den Funktions-Epilog. `break`, `continue`,
`do`/`while`, `switch` und `goto` gehören nicht zu Stufe 1.

<a id="sec-sysc-pointers"></a>

## 7. Zeiger, Arrays und Strings

Zeiger sind 32-Bit-Adressen. Array-Namen zerfallen zur Adresse ihres ersten
Elements. Die Indizierung berechnet `base + index * element_size`; Zeigeraddition
und -subtraktion skalieren den numerischen Operanden mit dieser Größe, und die
Subtraktion kompatibler Zeiger dividiert die Adressdifferenz durch die
Elementgröße.

```c
int main() {
  int data[3];
  int* p = &data[1];
  int* q = data;
  *p = 7;
  int difference = p - q;
  q = q + 1;
  return data[1] + difference;
}
```

Für `int`-Elemente sind repräsentative erzeugte Instruktionen:

```asm
lea eax, [ebp-12]
shl ecx, 2
add eax, ecx
mov eax, [eax]
sub eax, ecx
sar eax, 2
```

Der genaue Frame-Offset und die Labelnamen hängen von der umgebenden Funktion ab.
Struct-Elemente verwenden ihre vollständige Größe; bei Größen, die keine
Zweierpotenz sind, werden `imul` für die Skalierung und `idiv` für die
Zeigerdifferenz verwendet.

- Array-Grenzen müssen positive Dezimalwerte bis höchstens 2147483647 sein,
  abhängig vom verfügbaren Speicher. Ein direkter nichtnegativer ganzzahliger
  Literal-Index außerhalb eines Arrays wird vom Analyzer abgelehnt. Berechnete
  oder nicht konstante Indizes werden in dieser Stufe zur Laufzeit nicht geprüft.
- Die Deklarationsgrammatik erlaubt höchstens ein `*`; Zeiger-auf-Zeiger-Typen
  gehören nicht zu Stufe 1. `n + p` ist wie `p + n` zulässig, `n - p` wird
  abgelehnt. `u32`-Indizes und Zeiger-Offsets werden abgelehnt. Zeigersubtraktion
  benötigt links einen Zeiger und auf beiden Seiten kompatible Zeigertypen.
- `&array` wird abgelehnt; verwende den Array-Namen oder `&array[0]`. `&*p` ist
  zulässig. Arrays können nicht zugewiesen oder initialisiert werden, und
  mehrdimensionale Arrays werden nicht unterstützt.
- Relationale Zeigervergleiche sind vorzeichenlos und verwenden die
  vorzeichenlosen Sprungmuster. Gleichheit und Ungleichheit vergleichen die
  Adresswerte direkt.

Stringliterale stellen eine einfache `char*`-Datenfolge bereit, keinen
C-Standardbibliotheks-Stringtyp:

```c
char* msg = "Hi";
int main() {
  asm {
    mov eax, 2
    mov ebx, [msg]
    mov ecx, 3
    int 0x80
  }
  return 0;
}
```

Die erzeugten Daten enthalten `msg: dd .Str1` und `.Str1: db 72, 105, 0`.
Die `asm`-Zeilen werden unverändert durchgereicht. `[msg]` lädt den in der
globalen Variable gespeicherten Zeiger; `msg` ohne Klammern bezeichnet den
Speicherort dieser Variable. Lokale Variablennamen sind in `asm`-Blöcken nicht
verfügbar.

<a id="sec-sysc-functions"></a>

## 8. Funktionen und Aufrufkonvention

Funktionen werden mit Rückgabetyp, Name, Parameterliste und Rumpf definiert. Es
gibt keine separaten Prototyp-Deklarationen. Für keine Parameter verwendet man
`f()`; `f(void)` wird abgelehnt, weil `void` kein Parametertyp ist. Funktionen
werden gesammelt, bevor ihre Rümpfe geprüft werden, sodass Rekursion und Aufrufe
späterer Definitionen funktionieren.

```c
int add(int a, int b) {
  return a + b;
}

int main() {
  return add(1, 2);
}
```

Der Aufruf wertet Argumente von rechts nach links aus und pusht sie. Der erste
Parameter liegt bei `[ebp+8]`, der zweite bei `[ebp+12]` usw. Der Aufrufer
entfernt die Argumente mit `add esp, 4*n`; das Ergebnis steht in `eax`. Die
aufgerufene Funktion sichert `ebx` und `ebp`; erzeugter Code verwendet `eax`,
`ecx` und `edx` als Scratch-Register.

```asm
mov eax, 2
push eax
mov eax, 1
push eax
call add
add esp, 8
```

Jede Funktion beginnt mit `push ebp; mov ebp, esp` und reserviert lokale Slots
mit `sub esp, 4*n`. Skalare Lokale belegen einen Slot, skalare Arrays einen Slot
pro Element, und Structs so viele Slots wie für ihre aufgerundete Gesamtgröße
nötig sind. Der Epilog ist `mov esp, ebp; pop ebp; ret` und wird bei jedem
Return sowie beim Fall-through ausgegeben. Parameter und Rückgaben dürfen
Skalar- oder Zeigertypen verwenden, aber keine ganzen Structs. Nicht-`void`-
Funktionen benötigen eine Wertrückgabe; `void`-Funktionen verwenden nackte
Returns und können keine Werte zurückgeben.

Ein Benutzerprogramm verwendet `int main()` ohne Parameter. Der Generator prüft,
dass `main` existiert und keine Parameter hat, und erzeugt dann die in Abschnitt 1
gezeigte `_start`-Sequenz. Kernelmodule lassen diesen Einstieg und die
`main`-Anforderung weg.

<a id="sec-sysc-kernel"></a>

## 9. Kernel-Attribute und roher Assembler

`__kernel` markiert eine gewöhnliche Ring-0-Funktion. `__interrupt(n)` markiert
einen IDT-Handler und verlangt den Rückgabetyp `void`, keine Parameter und einen
eindeutigen dezimalen Vektor von 0 bis 255. Beide Attribute stehen vor
Funktionsdefinitionen, nicht an Variablen. Diese Attribute werden nur im
Kernelmodul-Modus akzeptiert; die Benutzerprogramm-Generierung lehnt sie ab.

```c
__kernel int answer() {
  return 42;
}

__interrupt(32) void onTimer() {
  return;
}
```

Ein Kernelmodul hat kein `_start`. Sein kanonischer Link-Time-Ursprung für
`.text` ist `0xE0000000`; der Loader verschiebt das Image in einen zugewiesenen
Bereich in `0xE0000000..0xEFFFFFFF`. `__kernel`-Funktionen verwenden das
gewöhnliche `ret`-Epilog. Ein Interrupt-Handler sichert `eax`, `ecx` und `edx`
vor dem normalen Frame und stellt sie vor `iret` wieder her:

```asm
push eax
push ecx
push edx
push ebp
mov ebp, esp
mov esp, ebp
pop ebp
pop edx
pop ecx
pop eax
iret
```

Für die Vektoren 8, 13 und 14 verwirft der erzeugte Epilog zusätzlich das
Fehlercode-Wort der Maschine vor `iret`. Vektor `0x80` wird mit DPL 3
installiert, damit Software-Interrupts aus Ring 3 ihn erreichen können; andere
Vektoren verwenden DPL 0. Ein vorhandener Gast-IDT-Eintrag hat Vorrang vor dem
Java-Handler. Modulinstallation und Reset erfolgen im Editor; Reset stellt den
Java-Fallback wieder her und entlädt das Modul.

Roher Assembler ist in beiden Übersetzungsmodi über `asm { ... }` verfügbar:

```c
int counter;
__kernel void bump() {
  asm {
    mov eax, [counter]
    add eax, 1
    mov [counter], eax
  }
}
```

Die Zeilen werden nicht übersetzt und erhalten keine erzeugten `; sysc`-Kommentare.
Globale Namen bezeichnen Speicher und benötigen daher normalerweise einen
Speicheroperanden. Lokale Namen sind nicht sichtbar. Syscalls, Geräte-Ports und
MMIO können verwendet werden, aber privilegierte Instruktionen beachten weiterhin
die Ring-Regeln der Maschine; beispielsweise lösen `in`, `out` und `lidt` in
Ring 3 #GP aus. Roher Assembler ist ein simulatorspezifischer Ausweg, kein
portables C.

<a id="sec-sysc-codegen"></a>

## 10. Codegenerierung auf einen Blick

Die folgende Tabelle fasst die Darstellung jedes Konstrukts der Stufe 1 zusammen.
Assembler-Auszüge an anderen Stellen dieser Referenz lassen irrelevante Frame-Einrichtung
weg und verwenden illustrative Labelnamen; die tatsächliche Ausgabe des Generators
enthält die in Abschnitt 1 beschriebenen Quellzeilenkommentare.

| Konstrukt | Darstellung und erzeugtes Verhalten |
|---|---|
| Zahlen- und Zeichenliterale | `mov eax, value`; Zeichenwerte werden auf ihre niedrigen 8 Bit maskiert. |
| Stringliterale | Ein `.Str`-Label mit NUL-terminierten `db`-Bytes; der Ausdruck lädt die Labeladresse. |
| Globale Skalare | `.data`-Labels mit `db` für `char` und `dd` für andere Skalare; fehlende Initialisierer erzeugen null. |
| Lokale Skalare | `ebp`-relative Slots; Initialisierer speichern `eax` oder `al`, und nicht initialisierte Slots bleiben unverändert. |
| Arrays | Zusammenhängender Element-Speicher; Array-Ausdrücke verwenden ihre Basisadresse und die Indizierung skaliert mit der Elementgröße. |
| Structs | Natürlich ausgerichtete Felder, Tail Padding, mit null gefüllte globale Werte und Feldbasis-plus-Offset-Adressierung. |
| Zuweisung | Ein Store zu einer Variable, einem Frame-Slot, einer indizierten Adresse, einer dereferenzierten Adresse oder einer Feldadresse; verschachtelte Zuweisungen behalten den Wert in `eax`. |
| Arithmetische und bitweise Operatoren | `add`, `sub`, `imul`, `idiv`/`div`, `and`, `or`, `xor` und `not`. |
| Vergleiche | `cmp`, bedingte Sprünge und ein 0/1-Ergebnis in `eax`; relationale Zeiger- und `u32`-Vergleiche sind vorzeichenlos. |
| Logische Operatoren | Kurzschluss-Labelsequenzen für `&&` und `||`; `!` erzeugt einen normalisierten 0/1-Wert. |
| Adresse und Dereferenzierung | `lea` oder ein Datenlabel für `&`; ein Wort- oder Low-Byte-Ladezugriff für `*`. |
| Index- und Feldzugriff | Basis plus skalierter Index oder Feld-Offset, gefolgt vom passenden Lade- oder Speicherzugriff. |
| Aufrufe und Returns | Pushes von rechts nach links, `call`, Cleanup durch den Aufrufer, Ergebnis in `eax` und Frame-Epiloge. |
| `if`, `while`, `for` | Bedingungstests und explizite Label-Sprünge; Schleifenschritt und Return-Epiloge werden wie oben beschrieben erzeugt. |
| `asm`-Blöcke | Unveränderte Assembler-Zeilen ohne erzeugte Quellzeilenkommentare. |
| `__kernel`, `__interrupt` | Nur Kernelmodul-Funktionen, mit register-sichernden Handler-Prologen und gegebenenfalls `iret`-Epilogen. |

Globale Daten werden vor jeder Deklaration ausgerichtet, und String-Bytes werden
nach den globalen Variablen ausgegeben, damit ihre Labels frühere Offsets nicht
verändern. Struct-Padding ist sowohl in der Datengröße als auch in der
Array-Skalierung enthalten. Die Maschine, nicht der Compiler, meldet ungültige
Speicherzugriffe und Divisionsfehler während der Ausführung.

<a id="sec-sysc-editor"></a>

## 11. Editor und Build-Ablauf

Im Swing-Editor prüft **Prüfen** den ausgewählten Quelltext durch Parser und
semantische Analyse, ohne die Maschine zu verändern. **Schritt** und **Start**
erzeugen ein geändertes Benutzerprogramm vor der Ausführung neu. Das erzeugte
Assembler-Listing behält die `; sysc <Zeile>`-Zuordnung, sodass eine Instruktion
auf ihre Quellzeile zurückgeführt werden kann. Diagnosen enthalten die
1-basierte Quellzeile und Spalte.

Moduldokumente verwenden **Modul installieren** und **Zurücksetzen** statt des
Benutzerprogramm-Build-Pfads. Benutzerprogramme werden mit `_start` erzeugt;
Kernelmodule ohne diesen Einstieg. Ein fehlgeschlagener Build oder eine
fehlgeschlagene Modulinstallation lässt den aktuellen Maschinenzustand zur
Inspektion verfügbar, statt stillschweigend ein unvollständiges neues Programm
auszuführen.

<a id="sec-sysc-c"></a>

## 12. SysC im Vergleich zu Standard-C

Die folgende Tabelle ist der Transfer-Leitfaden für Studierende. „C“ bedeutet
hier die übliche gehostete C-Sprache und deren abstrakte Maschine, nicht die ABI
eines bestimmten Compilers.

| Bereich | SysC Stufe 1 | Standard-C und die erforderliche Übertragung |
|---|---|---|
| Grundtypen | `int` ist vorzeichenbehaftet 32 Bit, `char` vorzeichenlos 8 Bit und `u32` ein eigener strenger vorzeichenloser 32-Bit-Typ. Die C-Spezifizierer `signed` und `unsigned` sind nicht verfügbar; schreibe `int` oder `u32`. | C hat implementierungsabhängige Typbreiten und Zeichen-Vorzeichen. Verwende bei genauen Breiten Fixed-Width-Typen wie `int32_t`, `uint8_t` und `uint32_t`. |
| Vorzeichenlose Arithmetik | `u32` mischt nicht implizit mit `int` oder `char`; nur ein direktes ganzzahliges Literal erhält eine Sonderbehandlung. | C wendet die üblichen arithmetischen Konversionen an und kann vorzeichenbehaftete Werte in vorzeichenlose umwandeln. Mache Konversionen und Casts bei der Übersetzung explizit. |
| Überlauf und Fehler | Arithmetik verwendet 32-Bit-Maschinenergebnisse, beim Speichern in `char` mit der dokumentierten Kürzung auf das niedrige Byte. Division durch null, vorzeichenbehafteter Quotientenüberlauf und ungültige Zugriffe lösen Maschinenfehler aus. | C definiert vorzeichenlosen Überlauf, aber vorzeichenbehafteter Überlauf, Division durch null oder Quotientenüberlauf und ungültige Zugriffe sind undefined behavior. Behandle SysC-Maschinenfehler nicht als portable C-Semantik. |
| Gleitkomma und andere Typen | Es werden keine `float`-, `double`-, `long`-, `short`-, `bool`-, `enum`-, `union`- oder `typedef`-Deklarationen bereitgestellt. | Verwende einen passenden C-Typ und bilde die fehlende Abstraktion explizit ab; nimm nicht an, dass SysC die C-Deklaration akzeptiert. |
| Deklarationsspezifizierer | Die Spezifizierer `const`, `static`, `extern`, `volatile`, `register` und `inline` sind nicht verfügbar. | Entferne sie oder bilde ihre Wirkung explizit ab; SysC hat insbesondere keine entsprechende C-Semantik für Speicherdauer, Bindung, Optimierung oder Inline-Expansion. |
| Structs | Benannte Structs haben nur Skalar-/Zeiger-Felder, natürliches SysC-Layout und keine Whole-Value-Operationen, Methoden, verschachtelten Werte oder Array-Felder. | C erlaubt reichhaltigere Structs und Zuweisungen. Kopiere Felder einzeln und nimm nicht identisches Padding oder ABI-Layout an. |
| Zeiger | Eine `*`-Form auf Deklarationsebene, kompatible Elementtypen, element-skalierte Arithmetik und vorzeichenlose relationale Vergleiche. | C hat reichhaltigere Zeigerkonversionen, und seine relationalen Vergleichsregeln sind kein portables vorzeichenloses Adressmodell. Verwende `uintptr_t`, wenn ein vorzeichenloser Adressvergleich beabsichtigt ist. |
| Arrays | Eine Dimension, positive Grenzen, Array-Decay, keine Array-Zuweisung oder Initialisierer und keine Laufzeitprüfung berechneter oder nicht konstanter Indizes. | C unterstützt mehrdimensionale Arrays und Initialisierer. Auch sein Verhalten bei Out-of-Bounds ist keine Sicherheitsgarantie; leite aus den direkten Literal-Prüfungen von SysC keine ab. |
| Initialisierung | Globale Variablen werden mit null gefüllt und akzeptieren nur die aufgeführten Literalformen; lokale Variablen sind ohne ausdrückliche Initialisierung uninitialisiert. | C hat weiter gefasste Konstantenausdrücke und Aggregat-Initialisierung. Schreibe ausdrückliche Zuweisungen für SysC-Einschränkungen und initialisiere Lokale bewusst. |
| Funktionen | Nur Definitionen, keine Prototypen, eigene Stack-Konvention, keine Whole-Struct-Parameter oder Rückgaben und ein erforderlicher Benutzer-`main()`-Einstieg. | C hat Prototypen, eine Plattform-ABI und gehostete Startregeln. Mische nicht SysC-erzeugten Objektcode mit gewöhnlichem C-Objektcode. |
| Kontrollfluss | `if`, `while`, `for`, Blöcke und `return`; kein `break`, `continue`, `do`, `switch` oder `goto`. | Schreibe fehlende Kontrollkonstrukte mit den unterstützten Anweisungen und expliziten Zustandsvariablen um. |
| Operatoren | Keine Casts, `sizeof`, Ternary `?:`, `++`/`--`, zusammengesetzten Zuweisungen oder `->`; verwende `(*p).field`. | Ersetze diese durch ausdrückliche SysC-Ausdrücke, Zuweisungen und Feldzugriffe. |
| Präprozessor und Bibliothek | Keine Header, Makros, `#include`, `#define` oder Standardbibliothek. | Stelle die benötigten Deklarationen und Operationen direkt im Quelltext oder in rohem Assembler bereit; gehostete C-Bibliotheksaufrufe sind nicht verfügbar. |
| Kommentare und Literale | Keine C-artigen Kommentare oder Escape-Verarbeitung; Quellganzzahlen sind dezimal, mit rohem hexadezimalem Assembler in `asm`. | Dokumentiere außerhalb des Quelltexts und ersetze C-Escapes und Literalsyntax ausdrücklich. |
| Strings | NUL-terminierte `char*`-Daten ohne Bibliotheksroutinen und ohne Escape-Verarbeitung. | C-Strings haben dieselbe grobe Darstellung, aber Bibliotheksfunktionen und reichhaltigere Literalsyntax; rufe diese Routinen nicht in SysC auf. |
| Speichermodell | Flache simulierte 32-Bit-Adressen, keine für Programmierer sichtbare Segmentierung, deterministische logische Zeit und Maschinenfehler bei ungültigen Zugriffen. | Gehostetes C verwendet das Speichermodell und die Undefined-Behavior-Regeln seiner Implementierung. Übernimm keine Annahmen über Segmentierung, Timing oder Fehlerbehandlung. |
| Kernel-Funktionen | `__kernel`, `__interrupt(n)` und rohes `asm` sind simulatorspezifisch und unterliegen Ring- und Modulregeln. | Diese haben kein Standard-C-Äquivalent. Kapsle sie bei einer Portierung in einer plattformspezifischen Schicht. |

Bei der Übersetzung nach C solltest du die SysC-Typ- und Initialisierungsentscheidungen
explizit beibehalten, Fixed-Width-Typen verwenden, vorzeichenlose Konversionen
sichtbar machen, Struct-Felder statt Layout-Kompatibilität kopieren und die
eigene Aufrufkonvention sowie Kernel-Attribute als nicht portabel behandeln.
Bei der Übersetzung von C nach SysC musst du jedes oben aufgeführte Konstrukt
entfernen oder umschreiben, statt anzunehmen, dass der SysC-Compiler es akzeptiert.

<a id="sec-sysc-synchronization"></a>

## 13. Shared Memory und Synchronisation

Das Attribut `__shared` ist nur für globale Variablen in Benutzerprogrammen
zulässig. Der Generator legt diese Variablen in `.shared` statt in `.data` ab.
Die Shared-Seite beginnt fest bei `0xD0000000` und umfasst höchstens 4 KiB.
Das Anfangsprogramm definiert Layout und Anfangsbytes. Alle Prozesse verwenden
denselben physischen Rahmen; spätere Programme dürfen eine bytegleiche
Deklaration wiederholen oder sie weglassen. Abweichende Deklarationen und ein
nachträgliches Einführen von Shared Memory nach dem Boot werden abgelehnt.
Das Erzeugen eines Prozesses initialisiert die Seite nicht erneut. Kernel-
Module unterstützen `__shared` nicht. Snapshots erhalten aktuelle Inhalte und
die ursprüngliche Deklaration.

`xchg` mit einem Speicheroperand ist eine atomare Maschineninstruktion. Lesen
und Schreiben erscheinen mit demselben logischen Zeitstempel im Ereignisprotokoll;
ein Interrupt wird erst vor oder nach der vollständigen Instruktion behandelt.
Damit lässt sich Test-and-Set direkt zeigen:

```c
struct AtomicInt { int guard; int value; };
__shared struct AtomicInt sharedAtomic;

int atomicTestAndSet(int* target, int value) {
  int old;
  asm {
    mov ecx, [ebp+8]
    mov eax, [ebp+12]
    xchg eax, [ecx]
    mov [ebp-4], eax
  }
  return old;
}
```

T386-SX besitzt kein `cmpxchg`. Das vollständige Beispiel emuliert
Compare-and-Swap deshalb mit einem Guard aus Test-and-Set, Vergleich und
optionaler Ersetzung. Diese Emulation ist nur zwischen Teilnehmern atomar,
die denselben Guard beachten; sie ist keine versteckte Hardware-Instruktion.

Die Semaphore `semWait` und `semSignal` verwenden denselben sichtbaren
Guard-Mechanismus. Ein wartender Prozess gibt den Guard frei und ruft `yield`
auf. Er wird nicht vom Kernel in den Zustand `BLOCKED` versetzt und wartet
niemals gegen die Wanduhr. Wettbewerb und Interleavings bleiben dadurch
deterministisch und im Ereignisprotokoll sowie auf der Konsole sichtbar; ein
Deadlock zeigt sich als Nichtterminierung.

Das lauffähige Beispiel [`14-synchronisation.sysc`](../../examples/14-synchronisation.sysc)
lädt denselben Quelltext zweimal. Compare-and-Swap verteilt die Rollen und zwei
mit null initialisierte Semaphore erzeugen deterministisch die Konsolenausgabe
`ABC`. Private globale Daten bleiben dabei prozesslokal.

Weitere kanonische Beispiele verwenden dieselben deterministischen Primitive:

- [`15-producer-consumer.sysc`](../../examples/15-producer-consumer.sysc):
  Zwei Prozesse übertragen drei Elemente über einen Pufferplatz und erzeugen
  `ABC`; Puffer-, Semaphor- und Summenendwerte werden geprüft.
- [`16-readers-writers.sysc`](../../examples/16-readers-writers.sysc): Zwei
  Leser beobachten gleichzeitig Wert 5, bevor ein Schreiber ihn auf 6 ändert
  und `W` ausgibt; die Tests prüfen Lesermaximum und Ausschlussflag.
- [`17-dining-philosophers.sysc`](../../examples/17-dining-philosophers.sysc):
  Drei Philosophen fordern Gabeln in globaler Reihenfolge an, speisen einmal
  und erzeugen `ABC` ohne Wait-Zyklus.
- [`18-deadlock.sysc`](../../examples/18-deadlock.sysc): Zwei Prozesse
  verwenden absichtlich entgegengesetzte Sperrreihenfolgen. Nach 20.000
  Schritten ist Nichtterminierung mit `syncWaitFor=[2,1]` und Zyklus
  `1 -> 2 -> 1` der erwartete Zustand.
- [`19-bankers-algorithm.sysc`](../../examples/19-bankers-algorithm.sysc):
  Der Sicherheitsalgorithmus berechnet den Bedarf und die eindeutige sichere
  Sequenz `P1 -> P0 -> P2` für drei Prozesse und zwei Ressourcen und gibt `S`
  aus.

Der schreibgeschützte Tab **Synchronisation** zeigt Shared-Wörter und
Prozesszustände. `syncProcessCount` und `syncWaitFor` stellen Wait-for-Kanten
und Zyklen bereit; die `bank…`-Symbole stellen Ressourcenmatrizen und die
sichere Sequenz bereit. Die genauen Ladeprotokolle und alle erwarteten Endzustände
stehen in der [Beispielübersicht](../../examples/README.md). Siehe auch die
[Oberflächenansicht](user-interface.md#sec-synchronization).

<a id="sec-sysc-examples"></a>

## 14. Kanonische Beispiele und weiterführende Literatur

Die ausführbaren Beispiele in [`examples/README.md`](../../examples/README.md)
zeigen vollständige Benutzerprogramme und Kernelmodule. Insbesondere die
Scheduler-, Seitenersetzungs-, Trap-Handler-, `13-structs-u32.sysc`- und
Synchronisationsbeispiele demonstrieren die Sprache in Ende-zu-Ende-Maschinenläufen. Führe alle kanonischen
Beispiele mit folgendem Befehl aus:

```sh
mvn -q -pl sysomat-ui -am \
  -Dtest=ExamplesTest,SyscExamplesTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

Die normative Grammatik steht in [`sysc-grammar.ebnf`](../sysc-grammar.ebnf), und
die detaillierten Generierungsregeln in [`sysc-codegen.md`](../sysc-codegen.md).
Die Maschineninstruktionen und Privilegienregeln sind in [`ISA.md`](../ISA.md)
spezifiziert. Diese Entwicklerdokumente ergänzen diese eigenständige
Benutzerreferenz; die Beispiele und diese Seite sind der Einstieg für Studierende.

Zurück zur [Handbuchübersicht](index.md) oder zur
[englischen SysC-Referenz](sysc-reference-en.md).
