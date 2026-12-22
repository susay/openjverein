package de.jost_net.JVerein.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.willuhn.util.ProgressMonitor;

/**
 * Characterization tests for {@link CSVFileHelper}, which checks and prepares
 * the CSV file before the migration reads it.
 * <p>
 * Tested: integrity check (column count, blanks next to the separator, missing
 * header) and the renaming of duplicate header columns. Cases marked "Known
 * defect" pin behaviour that is wrong today.
 * <p>
 * Real: temporary files. Mocked: only the {@link ProgressMonitor}.
 */
class CSVFileHelperTest
{
  @TempDir
  Path tempDir;

  private final CSVFileHelper helper = new CSVFileHelper();

  private ProgressMonitor monitor;

  @BeforeEach
  void setUp()
  {
    monitor = mock(ProgressMonitor.class);
  }

  private File datei(String inhalt) throws Exception
  {
    File file = tempDir.resolve("import.csv").toFile();
    Files.write(file.toPath(), inhalt.getBytes(StandardCharsets.ISO_8859_1));
    return file;
  }

  private boolean pruefe(String inhalt) throws Exception
  {
    return helper.checkCSVIntegrity(monitor, datei(inhalt));
  }

  // ---- checkCSVIntegrity ----

  @Test
  void gueltigeDateiBestehtPruefung() throws Exception
  {
    assertTrue(pruefe("a;b;c\n1;2;3\n4;;6\n"));

    verify(monitor, never()).setStatusText(anyString());
  }

  @Test
  void windowsZeilenendenBestehenPruefung() throws Exception
  {
    assertTrue(pruefe("a;b;c\r\n1;2;3\r\n"));
  }

  @Test
  void leerzeichenInnerhalbEinesWertsIstErlaubt() throws Exception
  {
    assertTrue(pruefe("a;b\nHauptstr. 1;x\n"));
  }

  @Test
  void zuWenigeSpaltenFallenAuf() throws Exception
  {
    assertFalse(pruefe("a;b;c\n1;2;3\n1;2\n"));

    verify(monitor)
        .setStatusText(contains("Anzahl der Spalten in Zeile: 3 passt nicht"));
  }

  @Test
  void zuVieleSpaltenFallenAuf() throws Exception
  {
    assertFalse(pruefe("a;b\n1;2;3\n"));

    verify(monitor)
        .setStatusText(contains("Anzahl der Spalten in Zeile: 2 passt nicht"));
  }

  @Test
  void leerzeichenNachSemikolonFaelltAuf() throws Exception
  {
    assertFalse(pruefe("a;b\n1; 2\n"));

    verify(monitor).setStatusText(contains("Leerzeichen nach einem Semikolon"));
  }

  @Test
  void leerzeichenVorSemikolonFaelltAuf() throws Exception
  {
    assertFalse(pruefe("a;b\n1 ;2\n"));

    verify(monitor).setStatusText(contains("Leerzeichen vor einem Semikolon"));
  }

  @Test
  void leereDateiFaelltAuf() throws Exception
  {
    assertFalse(pruefe(""));

    verify(monitor).setStatusText(contains("Keine Daten oder keine Kopfzeile"));
  }

  @Test
  void kopfzeileOhneZeilenumbruchFaelltAuf() throws Exception
  {
    assertFalse(pruefe("a;b;c"));

    verify(monitor).setStatusText(contains("Keine Daten oder keine Kopfzeile"));
  }

  @Test
  void nurKopfzeileBestehtPruefung() throws Exception
  {
    assertTrue(pruefe("a;b;c\n"));
  }

  @Test
  void letzteZeileOhneZeilenumbruchWirdNichtGeprueft() throws Exception
  {
    // Known defect: columns are only counted at a line break.
    assertTrue(pruefe("a;b;c\n1;2;3\n1;2"));
  }

  @Test
  void dateiGroesserAlsLesepufferWirdVollstaendigGeprueft() throws Exception
  {
    String zeile = "1234567890;abcdefghij;xyz\n";
    String gueltig = "a;b;c\n" + zeile.repeat(200);

    assertTrue(pruefe(gueltig));
    assertFalse(pruefe(gueltig + "1;2\n"));
  }

  /**
   * Valid content of exactly 1020 bytes, so that the next four bytes end at the
   * 1024 byte read buffer of the check.
   */
  private static String bisKurzVorPuffergrenze()
  {
    return "a;b\n" + "x;y\n".repeat(254);
  }

  @Test
  void leerzeichenNachSemikolonAnPuffergrenzeFaelltNichtAuf() throws Exception
  {
    // Known defect: the blank is the first byte of the next buffer and the
    // preceding separator is no longer available.
    assertTrue(pruefe(bisKurzVorPuffergrenze() + "123; 2\n"));
  }

  @Test
  void leerzeichenVorSemikolonAnPuffergrenzeFaelltNichtAuf() throws Exception
  {
    // Known defect: the blank is the last byte of the buffer and the
    // following separator is not yet read.
    assertTrue(pruefe(bisKurzVorPuffergrenze() + "123 ;2\n"));
  }

  @Test
  void fehlendeDateiFaelltAuf()
  {
    assertFalse(helper.checkCSVIntegrity(monitor,
        tempDir.resolve("fehlt.csv").toFile()));
  }

  // ---- readHeader ----

  @Test
  void kopfzeileWirdGetrimmtUndLeereSpaltenBenannt() throws Exception
  {
    assertEquals(List.of("a", "unnamed", "b"),
        helper.readHeader(datei(" a ;;b\n1;2;3\n")));
  }

  @Test
  void leereSpaltenAmEndeDerKopfzeileEntfallen() throws Exception
  {
    // Known defect: trailing empty header columns are dropped instead of
    // being named "unnamed".
    assertEquals(List.of("a", "b"), helper.readHeader(datei("a;b;;\n")));
  }

  // ---- replaceDuplicates ----

  @Test
  void eindeutigeSpaltenBleibenUnveraendert()
  {
    List<String> spalten = List.of("a", "b", "c");

    assertEquals(spalten, helper.replaceDuplicates(spalten));
  }

  @Test
  void doppelteSpaltenWerdenNummeriert()
  {
    assertEquals(List.of("a#1", "b", "a#2", "a#3"),
        helper.replaceDuplicates(List.of("a", "b", "a", "a")));
  }

  @Test
  void nummerierungWeichtVorhandenenNamenAus()
  {
    assertEquals(List.of("a#2", "a#3", "a#1"),
        helper.replaceDuplicates(List.of("a", "a", "a#1")));
  }

  // ---- replaceDuplicateColumn ----

  @Test
  void dateiMitEindeutigenSpaltenWirdUnveraendertZurueckgegeben()
      throws Exception
  {
    File file = datei("a;b\n1;2\n");

    assertSame(file, helper.replaceDuplicateColumn(file));
  }

  @Test
  void dateiMitDoppeltenSpaltenWirdAlsKopieMitNeuerKopfzeileGeliefert()
      throws Exception
  {
    File file = datei("a;b;a\n1;2;3\n4;5;6\n");

    File kopie = helper.replaceDuplicateColumn(file);

    assertNotEquals(file, kopie);
    assertEquals("import.csv_tmp", kopie.getName());
    assertEquals(List.of("a#1;b;a#2", "1;2;3", "4;5;6"),
        Files.readAllLines(kopie.toPath(), StandardCharsets.ISO_8859_1));
    assertEquals(List.of("a;b;a", "1;2;3", "4;5;6"),
        Files.readAllLines(file.toPath(), StandardCharsets.ISO_8859_1));
  }

  @Test
  void fehlendeDateiLiefertNull()
  {
    assertNull(
        helper.replaceDuplicateColumn(tempDir.resolve("fehlt.csv").toFile()));
  }
}
