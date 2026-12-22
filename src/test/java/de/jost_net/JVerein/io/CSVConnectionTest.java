package de.jost_net.JVerein.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Characterization tests for {@link CSVConnection}, the csvjdbc based reader
 * of the migration file.
 * <p>
 * Tested: reading header and rows, quoted values, charset handling and file
 * names that are not valid SQL table names. Cases marked "Known defect" pin
 * behaviour that is wrong today.
 * <p>
 * Real: csvjdbc driver and temporary files. Nothing is mocked.
 */
class CSVConnectionTest
{
  @TempDir
  Path tempDir;

  private final CSVConnection csv = new CSVConnection();

  @AfterEach
  void tearDown() throws Exception
  {
    csv.closeCsvDB();
  }

  private File datei(String name, Charset charset, String... zeilen)
      throws Exception
  {
    File file = tempDir.resolve(name).toFile();
    Files.write(file.toPath(), List.of(zeilen), charset);
    return file;
  }

  private void oeffne(String name, Charset charset, String... zeilen)
      throws Exception
  {
    assertTrue(csv.setCSVFile(datei(name, charset, zeilen)));
    csv.openCsvDB();
  }

  private String ersterWert(String spalte) throws Exception
  {
    ResultSet rs = csv.getData();
    rs.beforeFirst();
    assertTrue(rs.next());
    return rs.getString(spalte);
  }

  @Test
  void kopfzeileUndZeilenWerdenGelesen() throws Exception
  {
    oeffne("import.csv", StandardCharsets.ISO_8859_1, "Name;Ort", "Müller;Köln",
        "Meier;");

    assertEquals("import", csv.getFileName());
    assertEquals(List.of("Name", "Ort"), csv.getColumnHeaders());
    assertEquals(2, csv.getNumberOfRows());
    assertEquals("Müller", ersterWert("Name"));
    assertEquals("Köln", ersterWert("Ort"));
  }

  @Test
  void leererWertIstLeererString() throws Exception
  {
    oeffne("import.csv", StandardCharsets.ISO_8859_1, "Name;Ort", "Meier;");

    assertEquals("", ersterWert("Ort"));
  }

  @Test
  void dateiNurMitKopfzeileHatKeineZeilen() throws Exception
  {
    oeffne("import.csv", StandardCharsets.ISO_8859_1, "Name;Ort");

    assertEquals(0, csv.getNumberOfRows());
  }

  @Test
  void wertInAnfuehrungszeichenDarfTrennzeichenEnthalten() throws Exception
  {
    oeffne("import.csv", StandardCharsets.ISO_8859_1, "Name;Ort",
        "\"Meier; geb. Schulz\";Köln");

    assertEquals("Meier; geb. Schulz", ersterWert("Name"));
  }

  @Test
  void utf8DateiWirdAlsIso88591Gelesen() throws Exception
  {
    oeffne("import.csv", StandardCharsets.UTF_8, "Name;Ort", "Müller;Köln");

    // Known defect: the charset is fixed, UTF-8 umlauts are garbled.
    assertEquals("MÃ¼ller", ersterWert("Name"));
  }

  @Test
  void dateinameMitLeerzeichenKannNichtGelesenWerden() throws Exception
  {
    oeffne("meine mitglieder.csv", StandardCharsets.ISO_8859_1, "Name;Ort",
        "Meier;Köln");

    // Known defect: the file name is used unquoted as SQL table name.
    SQLException e = assertThrows(SQLException.class, () -> csv.getData());
    assertEquals("Konnte Daten nicht aus der Datei lesen", e.getMessage());
  }

  @Test
  void dateinameMitBindestrichWirdGelesen() throws Exception
  {
    oeffne("mitglieder-2024.csv", StandardCharsets.ISO_8859_1, "Name;Ort",
        "Meier;Köln");

    assertEquals("Meier", ersterWert("Name"));
  }

  @Test
  void andereDateiendungWirdGelesen() throws Exception
  {
    oeffne("import.txt", StandardCharsets.ISO_8859_1, "Name;Ort",
        "Meier;Köln");

    assertEquals("Meier", ersterWert("Name"));
  }

  @Test
  void dateinameOhneEndungWirftException() throws Exception
  {
    File file = datei("import", StandardCharsets.ISO_8859_1, "Name;Ort");

    // Known defect: no check for a missing file extension.
    assertThrows(StringIndexOutOfBoundsException.class,
        () -> csv.setCSVFile(file));
  }

  @Test
  void fehlendeDateiWirdAbgelehnt()
  {
    assertFalse(csv.setCSVFile(tempDir.resolve("fehlt.csv").toFile()));
  }
}
