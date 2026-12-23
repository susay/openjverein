package de.jost_net.JVerein.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import de.jost_net.JVerein.util.EncodingErkennung;
import de.willuhn.util.ApplicationException;

class CsvTabelleTest
{
  @TempDir
  Path ordner;

  @Test
  void zeilennummernSindWieInExcel() throws Exception
  {
    // Zeile 1 leer, 2 Kopf, 3 Zelle mit Umbruch, 4 und 5 leer, 6 Berta
    CsvTabelle t = new CsvTabelle(
        "\nname;ort\nAnna;\"Bad\nOrt\"\n\n;\nBerta;Hof\n");

    assertEquals(2, t.getKopf().nummer());
    assertTrue(t.next());
    assertEquals(3, t.getRow());
    assertEquals("Bad\nOrt", t.getString("ort"));
    assertTrue(t.next());
    assertEquals(6, t.getRow());
    assertEquals("Berta", t.getString("name"));
    assertFalse(t.next());
    assertTrue(t.absolute(3));
    assertEquals("Anna", t.getString("NAME"));
    assertFalse(t.absolute(4));
  }

  @ParameterizedTest
  @ValueSource(strings = { "\n", "\r\n", "\r" })
  void alleZeilenendenWerdenErkannt(String ende) throws Exception
  {
    CsvTabelle t = new CsvTabelle(
        "name;ort" + ende + "Anna;Hof" + ende + "Berta;Ulm");

    assertEquals(List.of("Anna", "Hof"), t.getZeilen().get(0).werte());
    assertEquals(3, t.getZeilen().get(1).nummer());
  }

  @Test
  void anfuehrungszeichenSchuetzenDenInhalt() throws Exception
  {
    CsvTabelle t = new CsvTabelle(
        "a;b;c\n\"x;y\" ; \"sagt \"\"ja\"\"\";5\" Rohr");

    assertEquals(List.of("x;y", "sagt \"ja\"", "5\" Rohr"),
        t.getZeilen().get(0).werte());
  }

  @ParameterizedTest
  @ValueSource(strings = { "name;ort\nAnna;Hof\nBerta;\"Ulm\nCarla;Bonn",
      "name;ort\nAnna;Hof\nBerta;\"Ulm\" Mitte\nCarla;Bonn" })
  void falschesAnfuehrungszeichenNenntZeileUndSpalte(String text)
  {
    ApplicationException e = assertThrows(ApplicationException.class,
        () -> new CsvTabelle(text));
    assertTrue(e.getMessage().startsWith("Zeile 3, Spalte B: "),
        e.getMessage());
  }

  @Test
  void leereDateiWirdGemeldet()
  {
    assertEquals("Die Datei ist leer.",
        assertThrows(ApplicationException.class, () -> new CsvTabelle("\n;;\n"))
            .getMessage());
  }

  @Test
  void fehlendeZellenSindLeerUndFehlendeSpaltenEinFehler() throws Exception
  {
    CsvTabelle t = new CsvTabelle("name;ort\nAnna");
    t.next();

    assertEquals("", t.getString("ort"));
    assertThrows(SQLException.class, () -> t.getString("plz"));
  }

  @ParameterizedTest
  @CsvSource({ "0,A", "25,Z", "26,AA", "51,AZ", "52,BA", "702,AAA" })
  void spaltenHeissenWieInExcel(int index, String erwartet)
  {
    assertEquals(erwartet, CsvTabelle.buchstabe(index));
  }

  @ParameterizedTest
  @ValueSource(strings = { "UTF-8", "windows-1252", "UTF-16" })
  void umlauteUndMarkierungAmAnfang(String encoding) throws Exception
  {
    // Java schreibt bei UTF-16 die Markierung selbst
    String bom = encoding.equals("UTF-8") ? "\uFEFF" : "";
    // Dateinamen mit Leerzeichen, Punkten und Klammern sind üblich
    File file = Files.write(ordner.resolve("Mitglieder 23.12.2026 (2).csv"),
        (bom + "name;ort\nMüßig;Köln").getBytes(Charset.forName(encoding)))
        .toFile();

    CsvTabelle t = new CsvTabelle(file, encoding);

    assertEquals(0, t.indexOf("name"));
    assertEquals(List.of("Müßig", "Köln"), t.getZeilen().get(0).werte());
    assertEquals(encoding,
        EncodingErkennung.erkenne(file));
  }
}
