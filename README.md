# Radsport-Plugin für OpenJVerein

Lizenzübersicht, LSB-Meldung und verschlüsselter Datenaustausch zwischen Geschäftsführung und Kasse.
Entwickelt wird es für OpenJVerein 5.0 und Jameica 2.12.

Wer das Plugin nur benutzen will, braucht nichts zu bauen. Dafür genügt die fertige Datei
`openjverein.radsport-<Version>.zip`, weiter bei [In Jameica laden](#in-jameica-laden).

## Voraussetzungen

- Ein JDK ab Version 17. `javac -version` muss in PowerShell eine Version ab 17 anzeigen.
  Eine reine Java-Laufzeit (JRE) reicht nicht.
- Internetzugang beim ersten Bauen.
- Maven muss **nicht** installiert sein. `mvnw.cmd` lädt es beim ersten Aufruf selbst herunter.

## Ordner

Beide Quelltexte liegen in getrennten Ordnern nebeneinander:

```
C:\GitHub\openjverein       OpenJVerein 5.0 mit Schreibschutz
C:\GitHub\radsport-plugin   dieses Plugin
```

Es sind zwei verschiedene Programme. Bitte nicht im selben Ordner zwischen ihren Branches wechseln, weil die
gebauten Dateien des einen dann im anderen liegen bleiben.

## 1. OpenJVerein mit Schreibschutz bauen

Das Plugin wird gegen OpenJVerein übersetzt. Deshalb muss OpenJVerein einmal zuerst gebaut werden.

In `quelltext.zip` liegen Git-Branches als Dateien mit der Endung `.bundle`:

| Datei und Branch | Inhalt |
| --- | --- |
| `radsport-5.0` | Schreibschutz und Import-Verbesserung zusammen, damit ist die fertige ZIP-Datei gebaut |
| `schreibschutz-5.0` | nur der Schreibschutz |
| `import-beitragsgruppen` | nur die Import-Verbesserung |

Zum Bauen reicht die erste. Sie nach `C:\GitHub` legen und einmalig einlesen. Der Branch entsteht nur auf dem eigenen
Rechner:

```powershell
cd C:\GitHub\openjverein
git fetch origin
git fetch ..\radsport-5.0.bundle radsport-5.0:radsport-5.0
git switch radsport-5.0
```

Alle bauen auf dem `master` des Forks vom 21.12.2026 auf (Commit `7efb3731`). Zum Lesen liegen die beiden einzelnen
Änderungen auch als `.patch` bei. Danach bauen:

```powershell
..\radsport-plugin\mvnw.cmd '-Dbootstrap.host.artifacts=true' '-Pbootstrap-host-artifacts' generate-sources
..\radsport-plugin\mvnw.cmd install '-DskipTests'
```

Die Anführungszeichen sind in PowerShell nötig, sonst zerlegt es Angaben, die einen Punkt enthalten.

- Der erste Maven-Befehl lädt Jameica und Hibiscus und baut sie. Er ist nur beim ersten Mal nötig.
  Der Ordner `C:\GitHub\openjverein-bootstrap` entsteht dabei automatisch.
- Der zweite baut OpenJVerein und merkt es sich für den Bau des Plugins. Ohne `'-DskipTests'` laufen auch die Tests.
  Dafür ist Java 21 nötig, zum Bauen und Benutzen genügt Java 17.

Fertige Datei: `C:\GitHub\openjverein\target\releases\jverein.5.0.0.zip`

Mehr dazu steht in der `CONTRIBUTING.md` von OpenJVerein.

## 2. Radsport-Plugin bauen

```powershell
cd C:\GitHub\radsport-plugin
.\mvnw.cmd clean package
```

Fertige Datei: `C:\GitHub\radsport-plugin\target\openjverein.radsport-0.3.1.zip`

Nach einer Änderung am Plugin genügt dieser Schritt.

## In Jameica laden

Wer von 4.3.3 kommt: Die 5.0 stellt die Datenbank um, danach sperrt 4.3.3 sein Menü für diesen Bestand.
Vorher den Datenordner sichern.

Zum Ausprobieren empfiehlt sich ein eigener Datenordner, damit der echte Bestand unberührt bleibt. Jameica dazu aus
seinem Programmordner starten (der Name der Programmdatei kann abweichen):

```powershell
.\jameica-win64.exe -f C:\jameica-test
```

Ein neuer Datenordner ist leer. Dort müssen zuerst Hibiscus und OpenJVerein installiert werden.

1. In Jameica **Datei, Einstellungen, Plugins** öffnen.
2. **Plugin manuell installieren** wählen und die ZIP-Datei angeben. Die ZIP-Datei nicht entpacken.
   Reihenfolge: Hibiscus, OpenJVerein, Radsport.
3. Ist das Plugin schon vorhanden, stattdessen bei diesem Plugin **Manuell aktualisieren** wählen.
4. Jameica neu starten.

Links im Menü steht danach der Punkt **Radsport**.

## Wenn etwas nicht klappt

| Meldung oder Beobachtung | Ursache und Abhilfe |
|---|---|
| `"mvn" wurde nicht als Name eines Cmdlet ... erkannt` | Maven ist nicht installiert. `mvnw.cmd` wie oben verwenden. |
| `Could not find artifact io.github.openjverein:jverein` | Schritt 1 fehlt oder wurde mit `package` statt `install` ausgeführt. |
| `release version 17 not supported` oder `No compiler is provided` | Java ist zu alt oder kein JDK. Die Umgebungsvariable `JAVA_HOME` auf ein JDK ab 17 setzen. |
| Startseite von Jameica zeigt „Plugin-Fehler“ mit `compiled by a more recent version of the Java Runtime` | Das Plugin wurde für ein neueres Java gebaut. Das betraf 0.1.0 bis 0.3.0. Ab 0.3.1 genügt Java 17. |
| Tausende offene Änderungen aus `target` | Es sind gebaute Dateien aus dem anderen Branch. Nicht committen. Getrennte Ordner verwenden, siehe oben. |

## Version ändern

Die Versionsnummer steht nur in der `pom.xml` (`<version>`). Der Build trägt sie in die `plugin.xml` ein.
Die `plugin.xml` aus dem Quelltext deshalb nicht von Hand in Jameica kopieren.

## Tests

Die Dateien unter `test` laufen beim Bauen nicht mit. Sie brauchen die Testklassen von OpenJVerein.
