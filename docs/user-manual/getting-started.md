# Erste Schritte

<a id="sec-requirements"></a>

## Voraussetzungen

- JDK 21 oder neuer
- Maven 3.9 oder neuer
- eine grafische Desktopumgebung für die Swing-Oberfläche

<a id="sec-build"></a>

## Bauen

Führe den vollständigen Build im Wurzelverzeichnis des Repositories aus:

```sh
mvn -q verify
```

Der Build prüft alle Module und führt die Tests aus. Das startfähige FAT-JAR
wird im Modul `sysomat-dist` erzeugt.

<a id="sec-start"></a>

## Starten

```sh
java -jar sysomat-dist/target/sysomat.jar
```

Ein neues Fenster mit dem Demoprogramm wird geöffnet. Das Demoprogramm
berechnet `10 + 20 - 5`, speichert das Ergebnis in `total` und springt
anschließend wiederholt an den Anfang. Es gibt keine Konsolenausgabe; Register,
Speicher und Ereignisansichten zeigen die Ausführung Schritt für Schritt.

<a id="sec-examples"></a>

## Beispielprüfung

Die kanonischen Beispiele und ihre erwarteten Endzustände stehen in
[`examples/README.md`](../../examples/README.md). Prüfe alle Beispiele mit:

```sh
mvn -q -pl sysomat-ui -am \
  -Dtest=ExamplesTest,SyscExamplesTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

<a id="sec-next"></a>

## Weiter

Nach dem Start beschreibt die Seite [Benutzeroberfläche](user-interface.md),
wie du Menüs, Ausführung und Sitzungen bedienst. Die englische Fassung beginnt
auf [getting-started-en.md](getting-started-en.md).
