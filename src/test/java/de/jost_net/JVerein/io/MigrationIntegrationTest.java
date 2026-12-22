package de.jost_net.JVerein.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.io.File;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.rmi.RemoteException;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.jost_net.JVerein.Einstellungen;
import de.jost_net.JVerein.Einstellungen.Property;
import de.jost_net.JVerein.keys.Beitragsmodel;
import de.jost_net.JVerein.keys.Datentyp;
import de.jost_net.JVerein.keys.HerkunftSpende;
import de.jost_net.JVerein.keys.SepaMandatIdSource;
import de.jost_net.JVerein.keys.Spendenart;
import de.jost_net.JVerein.keys.Zahlungsweg;
import de.jost_net.JVerein.rmi.Beitragsgruppe;
import de.jost_net.JVerein.rmi.Eigenschaft;
import de.jost_net.JVerein.rmi.EigenschaftGruppe;
import de.jost_net.JVerein.rmi.Eigenschaften;
import de.jost_net.JVerein.rmi.Felddefinition;
import de.jost_net.JVerein.rmi.Mitglied;
import de.jost_net.JVerein.rmi.Mitgliedstyp;
import de.jost_net.JVerein.rmi.Sollbuchung;
import de.jost_net.JVerein.rmi.Spendenbescheinigung;
import de.jost_net.JVerein.rmi.Wiedervorlage;
import de.jost_net.JVerein.rmi.Zusatzfelder;
import de.jost_net.JVerein.server.AbstractH2Test;
import de.jost_net.JVerein.util.JVDateFormatTTMMJJJJ;
import de.willuhn.datasource.rmi.DBIterator;
import de.willuhn.datasource.rmi.DBObject;
import de.willuhn.util.ApplicationException;
import de.willuhn.util.ProgressMonitor;

/**
 * Characterization tests for {@link Migration}, the CSV migration that replaces
 * the complete member stock.
 * <p>
 * Tested: field mapping, creation of Beitragsgruppen, Eigenschaften and
 * Zusatzfelder, deletion of the existing stock and the behaviour on invalid
 * rows. The tests pin the current behaviour; cases marked "Known defect"
 * document behaviour that is wrong today and must be adjusted together with the
 * fix.
 * <p>
 * Real: H2 test database and {@link CSVConnection} (csvjdbc) reading a
 * temporary ISO-8859-1 file. Mocked: only the {@link ProgressMonitor}. Not
 * covered: MigrationView (column assignment, dialogs) and
 * {@link CSVFileHelper}.
 */
public class MigrationIntegrationTest extends AbstractH2Test
{
  @TempDir
  Path tempDir;

  private ProgressMonitor monitor;

  @BeforeEach
  void setUp() throws Exception
  {
    monitor = mock(ProgressMonitor.class);

    Einstellungen.setEinstellung(Property.EXTERNEMITGLIEDSNUMMER, false);
    Einstellungen.setEinstellung(Property.EINTRITTSDATUMPFLICHT, false);
    Einstellungen.setEinstellung(Property.GEBURTSDATUMPFLICHT, false);
    Einstellungen.setEinstellung(Property.NICHTMITGLIEDGEBURTSDATUMPFLICHT,
        false);
    Einstellungen.setEinstellung(Property.INDIVIDUELLEBEITRAEGE, false);
    Einstellungen.setEinstellung(Property.ZAHLUNGSWEG, Zahlungsweg.ÜBERWEISUNG);
    Einstellungen.setEinstellung(Property.ZAHLUNGSRHYTMUS, 12);
    Einstellungen.setEinstellung(Property.BEITRAGSMODEL,
        Beitragsmodel.GLEICHERTERMINFUERALLE.getKey());
    Einstellungen.setEinstellung(Property.SEPAMANDATIDSOURCE,
        SepaMandatIdSource.DBID);
  }

  // ---- Helpers ----

  /**
   * Valid row with all necessary columns; pairs of column name and value
   * override or add columns.
   */
  public static Map<String, String> zeile(String... spalteUndWert)
  {
    Map<String, String> zeile = new LinkedHashMap<>();
    zeile.put("Mitglieds_Nr", "1");
    zeile.put("Anrede", "Frau");
    zeile.put("Titel", "");
    zeile.put("Nachname", "Mustermann");
    zeile.put("Vorname", "Anna");
    zeile.put("Strasse", "Hauptstr. 1");
    zeile.put("Plz", "12345");
    zeile.put("Ort", "Musterstadt");
    zeile.put("Geburtsdatum", "01.02.1980");
    zeile.put("Geschlecht", "w");
    zeile.put("Eintritt", "01.01.2010");
    zeile.put("Austritt", "");
    zeile.put("Kuendigung", "");
    zeile.put("Sterbetag", "");
    zeile.put("Email", "");
    zeile.put("Telefon_privat", "");
    zeile.put("Telefon_dienstlich", "");
    zeile.put("IBAN", "");
    zeile.put("Mandat_Datum", "");
    zeile.put("Beitragsart_1", "Erwachsene");
    zeile.put("Beitrag_1", "50");
    zeile.put("Zahlungsart", "u");
    for (int i = 0; i < spalteUndWert.length; i += 2)
    {
      zeile.put(spalteUndWert[i], spalteUndWert[i + 1]);
    }
    return zeile;
  }

  /** Column names of all rows, in order of first appearance. */
  @SafeVarargs
  public static Set<String> spalten(Map<String, String>... zeilen)
  {
    Set<String> spalten = new LinkedHashSet<>();
    for (Map<String, String> zeile : zeilen)
    {
      spalten.addAll(zeile.keySet());
    }
    return spalten;
  }

  /** Writes the rows as ISO-8859-1 file migration.csv into the directory. */
  @SafeVarargs
  public static File csvDatei(Path dir, Map<String, String>... zeilen)
      throws Exception
  {
    Set<String> spalten = spalten(zeilen);
    List<String> inhalt = new ArrayList<>();
    inhalt.add(String.join(";", spalten));
    for (Map<String, String> zeile : zeilen)
    {
      List<String> werte = new ArrayList<>();
      for (String spalte : spalten)
      {
        werte.add(zeile.getOrDefault(spalte, ""));
      }
      inhalt.add(String.join(";", werte));
    }

    File file = dir.resolve("migration.csv").toFile();
    Files.write(file.toPath(), inhalt, StandardCharsets.ISO_8859_1);
    return file;
  }

  /**
   * Runs the migration like MigrationView does, with every file column assigned
   * to the internal column of the same name.
   */
  @SafeVarargs
  private boolean importieren(Map<String, String>... zeilen) throws Exception
  {
    File file = csvDatei(tempDir, zeilen);

    Map<String, String> colMap = new HashMap<>();
    for (String spalte : spalten(zeilen))
    {
      colMap.put(spalte, spalte);
    }

    CSVConnection csv = new CSVConnection();
    assertTrue(csv.setCSVFile(file));
    csv.openCsvDB();
    try
    {
      return new Migration(monitor).importFile(csv.getData(),
          csv.getNumberOfRows(), colMap);
    }
    finally
    {
      csv.closeCsvDB();
    }
  }

  public static <T extends DBObject> int anzahl(Class<T> type) throws Exception
  {
    return Einstellungen.getDBService().createList(type).size();
  }

  public static <T extends DBObject> T einziges(Class<T> type, String spalte,
      String wert) throws Exception
  {
    DBIterator<T> it = Einstellungen.getDBService().createList(type);
    it.addFilter(spalte + " = ?", wert);
    if (!it.hasNext())
      return null;

    T result = it.next();
    if (it.hasNext())
      throw new AssertionError("Mehr als ein Treffer für " + wert);
    return result;
  }

  public static Mitglied mitglied(String vorname) throws Exception
  {
    return einziges(Mitglied.class, "vorname", vorname);
  }

  private static String datum(Date date)
  {
    return date == null ? null : new JVDateFormatTTMMJJJJ().format(date);
  }

  public static Mitglied createBestand() throws Exception
  {
    Beitragsgruppe gruppe = (Beitragsgruppe) Einstellungen.getDBService()
        .createObject(Beitragsgruppe.class, null);
    gruppe.setBezeichnung("Altgruppe");
    gruppe.setBetrag(new BigDecimal("10.00"));
    gruppe.setHasAltersstaffel(false);
    gruppe.store();

    Mitglied mitglied = (Mitglied) Einstellungen.getDBService()
        .createObject(Mitglied.class, null);
    mitglied.setMitgliedstyp(Long.valueOf(Mitgliedstyp.MITGLIED));
    mitglied.setPersonenart("n");
    mitglied.setName("Alt");
    mitglied.setVorname("Otto");
    mitglied.setGeschlecht("o");
    mitglied.setStrasse("");
    mitglied.setPlz("");
    mitglied.setOrt("");
    mitglied.setStaat("DE");
    mitglied.setAdressierungszusatz("");
    mitglied.setEintritt(new Date());
    mitglied.setZahlungsweg(Zahlungsweg.ÜBERWEISUNG);
    mitglied.setBeitragsgruppe(gruppe);
    mitglied.store();
    return mitglied;
  }

  private static void createSpendenbescheinigung(Date versanddatum)
      throws Exception
  {
    Spendenbescheinigung spende = (Spendenbescheinigung) Einstellungen
        .getDBService().createObject(Spendenbescheinigung.class, null);
    spende.setSpendenart(Spendenart.GELDSPENDE);
    spende.setHerkunftSpende(HerkunftSpende.KEINEANGABEN);
    spende.setUnterlagenWertermittlung(false);
    spende.setZeile1("Otto Alt");
    spende.setSpendedatum(new Date());
    spende.setBescheinigungsdatum(new Date());
    spende.setBetrag(new BigDecimal("20.00"));
    spende.setVersanddatum(versanddatum);
    spende.store();
  }

  private static Felddefinition createFelddefinition(String name, int datentyp)
      throws Exception
  {
    Felddefinition feld = (Felddefinition) Einstellungen.getDBService()
        .createObject(Felddefinition.class, null);
    feld.setName(name);
    feld.setLabel(name);
    feld.setDatentyp(datentyp);
    feld.setLaenge(255);
    feld.store();
    return feld;
  }

  private static Zusatzfelder zusatzfeld(Mitglied mitglied, Felddefinition feld)
      throws Exception
  {
    DBIterator<Zusatzfelder> it = Einstellungen.getDBService()
        .createList(Zusatzfelder.class);
    it.addFilter("mitglied = ?", mitglied.getID());
    it.addFilter("felddefinition = ?", feld.getID());
    return it.hasNext() ? it.next() : null;
  }

  // ---- Stammdaten ----

  @Test
  void stammdatenWerdenUebernommen() throws Exception
  {
    assertTrue(importieren(zeile("Mitglieds_Nr", "7", "Titel", "Dr.",
        "Nachname", "Müller", "Email", "anna@example.org", "Telefon_privat",
        "0123 456", "Telefon_dienstlich", "0789", "Kuendigung", "30.06.2024",
        "Austritt", "31.12.2024")));

    Mitglied anna = mitglied("Anna");
    assertNotNull(anna);
    assertEquals("7", anna.getID());
    assertEquals("Frau", anna.getAnrede());
    assertEquals("Dr.", anna.getTitel());
    assertEquals("Müller", anna.getName());
    assertEquals("Hauptstr. 1", anna.getStrasse());
    assertEquals("12345", anna.getPlz());
    assertEquals("Musterstadt", anna.getOrt());
    assertEquals("anna@example.org", anna.getEmail());
    assertEquals("0123 456", anna.getTelefonprivat());
    assertEquals("0789", anna.getTelefondienstlich());
    assertEquals("01.02.1980", datum(anna.getGeburtsdatum()));
    assertEquals("01.01.2010", datum(anna.getEintritt()));
    assertEquals("30.06.2024", datum(anna.getKuendigung()));
    assertEquals("31.12.2024", datum(anna.getAustritt()));
    assertEquals("n", anna.getPersonenart());
    assertEquals(Integer.valueOf(12), anna.getZahlungsrhythmus().getKey());
    assertEquals(Mitgliedstyp.MITGLIED, anna.getMitgliedstyp().getID());
    assertNull(anna.getExterneMitgliedsnummer());

    verify(monitor).setStatusText(
        "Import vollstaendig - Es wurden 1 Datensaetze importiert");
    verify(monitor, never()).log(anyString());
  }

  @Test
  void optionaleSpaltenWerdenUebernommen() throws Exception
  {
    assertTrue(importieren(zeile("Adressierungszusatz", "c/o Meier", "Handy",
        "0170 1", "Staat", "Deutschland", "Vermerk1", "eins", "Vermerk2",
        "zwei", "Individuellerbeitrag", "12,5", "Zahlungsrhytmus", "6",
        "Zahlungstermin", "3", "Personenart", "natuerlich")));

    Mitglied anna = mitglied("Anna");
    assertNotNull(anna);
    assertEquals("c/o Meier", anna.getAdressierungszusatz());
    assertEquals("0170 1", anna.getHandy());
    assertEquals("DE", anna.getStaatCode());
    assertEquals("eins", anna.getVermerk1());
    assertEquals("zwei", anna.getVermerk2());
    assertEquals(0,
        new BigDecimal("12.5").compareTo(anna.getIndividuellerBeitrag()));
    assertEquals(Integer.valueOf(6), anna.getZahlungsrhythmus().getKey());
    assertEquals("n", anna.getPersonenart());
    verify(monitor, never()).log(anyString());
  }

  @Test
  void juristischePersonWirdErkannt() throws Exception
  {
    assertTrue(importieren(zeile("Personenart", "Juristisch", "Vorname", "",
        "Nachname", "Firma GmbH", "Geburtsdatum", "")));

    Mitglied firma = einziges(Mitglied.class, "name", "Firma GmbH");
    assertNotNull(firma);
    assertEquals("j", firma.getPersonenart());
  }

  @Test
  void ungueltigePersonenartBrichtAb() throws Exception
  {
    // Known defect: exception carries no message, the reason is only logged.
    ApplicationException e = assertThrows(ApplicationException.class,
        () -> importieren(zeile("Personenart", "x")));

    assertNull(e.getMessage());
    verify(monitor).log(contains("Personenart für Mustermann, Anna"));
    assertEquals(0, anzahl(Mitglied.class));
  }

  @Test
  void ungueltigerIndividuellerBeitragWirdVerworfen() throws Exception
  {
    assertTrue(importieren(zeile("Individuellerbeitrag", "zwölf")));

    assertNull(mitglied("Anna").getIndividuellerBeitrag());
    verify(monitor)
        .log(contains("Individueller Beitrag fuer Mustermann, Anna"));
  }

  @Test
  void nichtNumerischerZahlungsrhythmusWirdZwoelfMonate() throws Exception
  {
    assertTrue(importieren(zeile("Zahlungsrhytmus", "jaehrlich")));

    assertEquals(Integer.valueOf(12),
        mitglied("Anna").getZahlungsrhythmus().getKey());
    verify(monitor).log(contains("Zahlungsrythmus bei: Mustermann, Anna"));
  }

  @Test
  void unbekannterStaatBrichtAb() throws Exception
  {
    ApplicationException e = assertThrows(ApplicationException.class,
        () -> importieren(zeile("Staat", "Atlantis")));

    assertEquals("Staat nicht erkannt: Atlantis", e.getMessage());
  }

  // ---- Mitgliedsnummer ----

  @Test
  void nichtNumerischeMitgliedsnummerBekommtDatenbankId() throws Exception
  {
    assertTrue(importieren(zeile("Mitglieds_Nr", "A-17")));

    Mitglied anna = mitglied("Anna");
    assertNotNull(anna);
    assertEquals("1", anna.getID());
  }

  @Test
  void externeMitgliedsnummerWirdGesetztWennAktiviert() throws Exception
  {
    Einstellungen.setEinstellung(Property.EXTERNEMITGLIEDSNUMMER, true);

    assertTrue(importieren(zeile("Mitglieds_Nr", "A-17")));

    assertEquals("A-17", mitglied("Anna").getExterneMitgliedsnummer());
  }

  @Test
  void leereMitgliedsnummerBrichtAb() throws Exception
  {
    Exception e = assertThrows(Exception.class,
        () -> importieren(zeile("Mitglieds_Nr", "")));

    assertEquals("Mitglieds_Nr ist leer", e.getMessage());
  }

  // ---- Geschlecht ----

  @Test
  void geschlechtWirdAusSpalteOderAnredeErmittelt() throws Exception
  {
    assertTrue(importieren(
        zeile("Mitglieds_Nr", "1", "Vorname", "A", "Geschlecht", "männlich"),
        zeile("Mitglieds_Nr", "2", "Vorname", "B", "Geschlecht", "Weiblich"),
        zeile("Mitglieds_Nr", "3", "Vorname", "C", "Geschlecht", "ohne"),
        zeile("Mitglieds_Nr", "4", "Vorname", "D", "Geschlecht", "", "Anrede",
            "Frau"),
        zeile("Mitglieds_Nr", "5", "Vorname", "E", "Geschlecht", "", "Anrede",
            "Herrn"),
        zeile("Mitglieds_Nr", "6", "Vorname", "F", "Geschlecht", "", "Anrede",
            "")));

    assertEquals("m", mitglied("A").getGeschlecht());
    assertEquals("w", mitglied("B").getGeschlecht());
    assertEquals("o", mitglied("C").getGeschlecht());
    assertEquals("w", mitglied("D").getGeschlecht());
    assertEquals("m", mitglied("E").getGeschlecht());
    assertEquals("o", mitglied("F").getGeschlecht());
  }

  // ---- Datumsformate ----

  @Test
  void datumsformateWerdenNormalisiert() throws Exception
  {
    assertTrue(importieren(
        zeile("Mitglieds_Nr", "1", "Vorname", "A", "Geburtsdatum", "1.2.1980",
            "Eintritt", "01/03/2010"),
        zeile("Mitglieds_Nr", "2", "Vorname", "B", "Geburtsdatum", "3.4.99",
            "Eintritt", "0.0.00"),
        zeile("Mitglieds_Nr", "3", "Vorname", "C", "Geburtsdatum", "5.6.05",
            "Eintritt", "00.00.0000")));

    assertEquals("01.02.1980", datum(mitglied("A").getGeburtsdatum()));
    assertEquals("01.03.2010", datum(mitglied("A").getEintritt()));
    assertEquals("03.04.1999", datum(mitglied("B").getGeburtsdatum()));
    assertNull(mitglied("B").getEintritt());
    assertEquals("05.06.2005", datum(mitglied("C").getGeburtsdatum()));
    assertNull(mitglied("C").getEintritt());
    verify(monitor).log("Fuer 5.6.05 wurde das 21 Jahrhundert angenommen");
  }

  @Test
  void sterbetagOhneAustrittSetztAustritt() throws Exception
  {
    assertTrue(importieren(zeile("Sterbetag", "15.05.2020")));

    Mitglied anna = mitglied("Anna");
    assertEquals("15.05.2020", datum(anna.getSterbetag()));
    assertEquals("15.05.2020", datum(anna.getAustritt()));
    verify(monitor)
        .log(contains("setze Austrittsdatum gleich dem Sterbedatum"));
  }

  @Test
  void fehlendesPflichtGeburtsdatumBrichtAb() throws Exception
  {
    Einstellungen.setEinstellung(Property.GEBURTSDATUMPFLICHT, true);

    ApplicationException e = assertThrows(ApplicationException.class,
        () -> importieren(zeile("Geburtsdatum", "")));

    assertEquals("Mustermann, Anna: Geburtsdatum fehlt!", e.getMessage());
  }

  @Test
  void fehlendesPflichtEintrittsdatumBrichtAb() throws Exception
  {
    Einstellungen.setEinstellung(Property.EINTRITTSDATUMPFLICHT, true);

    ApplicationException e = assertThrows(ApplicationException.class,
        () -> importieren(zeile("Eintritt", "")));

    assertEquals("Mustermann, Anna: Eintrittsdatum fehlt!", e.getMessage());
  }

  // ---- Zahlungsart und Bankverbindung ----

  @Test
  void zahlungsartenWerdenZugeordnet() throws Exception
  {
    assertTrue(importieren(
        zeile("Mitglieds_Nr", "1", "Vorname", "A", "Zahlungsart", "b"),
        zeile("Mitglieds_Nr", "2", "Vorname", "B", "Zahlungsart", "Barzahlung"),
        zeile("Mitglieds_Nr", "3", "Vorname", "C", "Zahlungsart",
            "Ueberweisung"),
        zeile("Mitglieds_Nr", "4", "Vorname", "D", "Zahlungsart", "paypal")));

    assertEquals(Zahlungsweg.BARZAHLUNG,
        mitglied("A").getZahlungsweg().intValue());
    assertEquals(Zahlungsweg.BARZAHLUNG,
        mitglied("B").getZahlungsweg().intValue());
    assertEquals(Zahlungsweg.ÜBERWEISUNG,
        mitglied("C").getZahlungsweg().intValue());
    assertEquals(Zahlungsweg.BARZAHLUNG,
        mitglied("D").getZahlungsweg().intValue());
    verify(monitor)
        .log(contains("ungueltige Zahlungsart. Bar wird angenommen"));
  }

  @Test
  void lastschriftMitBankverbindungWirdImportiert() throws Exception
  {
    assertTrue(importieren(zeile("Zahlungsart", "Lastschrift", "IBAN",
        "DE89370400440532013000", "BIC", "COBADEFFXXX", "Mandat_Datum",
        "01.01.2015", "Kontoinhaber", "Anna Mustermann")));

    Mitglied anna = mitglied("Anna");
    assertNotNull(anna);
    assertEquals(Zahlungsweg.BASISLASTSCHRIFT,
        anna.getZahlungsweg().intValue());
    assertEquals("DE89370400440532013000", anna.getIban());
    assertEquals("COBADEFFXXX", anna.getBic());
    assertEquals("01.01.2015", datum(anna.getMandatDatum()));
    assertEquals(Integer.valueOf(1), anna.getMandatVersion());
    assertEquals("Anna Mustermann", anna.getKontoinhaber());
  }

  @Test
  void lastschriftOhneIbanBrichtAb() throws Exception
  {
    // Known defect: exception carries no message, the reason is only logged.
    ApplicationException e = assertThrows(ApplicationException.class,
        () -> importieren(zeile("Zahlungsart", "l")));

    assertNull(e.getMessage());
    verify(monitor).log(contains("keine Bankverbindung (IBAN/BIC) vorhanden"));
  }

  @Test
  void ibanOhneBicLeitetKeineBicAb() throws Exception
  {
    assertTrue(importieren(zeile("IBAN", "DE89370400440532013000")));

    Mitglied anna = mitglied("Anna");
    assertEquals("DE89370400440532013000", anna.getIban());
    // Known defect: the BIC lookup checks the IBAN before it is set.
    assertEquals("", anna.getBic());
  }

  @Test
  void ungueltigeIbanBrichtAb() throws Exception
  {
    ApplicationException e = assertThrows(ApplicationException.class,
        () -> importieren(zeile("IBAN", "DE00123")));

    assertEquals("Ungültige IBAN", e.getMessage());
  }

  // ---- Beitragsgruppen ----

  @Test
  void beitragsgruppenWerdenAusDateiAngelegt() throws Exception
  {
    assertTrue(importieren(
        zeile("Mitglieds_Nr", "1", "Vorname", "A", "Beitragsart_1",
            "Erwachsene", "Beitrag_1", "50"),
        zeile("Mitglieds_Nr", "2", "Vorname", "B", "Beitragsart_1", "Jugend",
            "Beitrag_1", "12,5"),
        zeile("Mitglieds_Nr", "3", "Vorname", "C", "Beitragsart_1",
            "Erwachsene", "Beitrag_1", "50")));

    assertEquals(2, anzahl(Beitragsgruppe.class));
    Beitragsgruppe erwachsene = einziges(Beitragsgruppe.class, "bezeichnung",
        "Erwachsene");
    Beitragsgruppe jugend = einziges(Beitragsgruppe.class, "bezeichnung",
        "Jugend");
    assertEquals(0, new BigDecimal("50").compareTo(erwachsene.getBetrag()));
    assertEquals(0, new BigDecimal("12.5").compareTo(jugend.getBetrag()));
    assertEquals(erwachsene.getID(), mitglied("A").getBeitragsgruppe().getID());
    assertEquals(jugend.getID(), mitglied("B").getBeitragsgruppe().getID());
    assertEquals(erwachsene.getID(), mitglied("C").getBeitragsgruppe().getID());
  }

  @Test
  void langeBeitragsartWirdGekuerzt() throws Exception
  {
    String lang = "Beitragsart mit mehr als dreissig Zeichen";

    assertTrue(importieren(zeile("Beitragsart_1", lang)));

    // Known defect: cut to 29 characters although 30 are allowed.
    assertEquals(lang.substring(0, 29),
        mitglied("Anna").getBeitragsgruppe().getBezeichnung());
    verify(monitor).log(contains("maximale Laenge von 30 Zeichen"));
  }

  // ---- Eigenschaften ----

  @Test
  void eigenschaftenWerdenMitGruppeAngelegt() throws Exception
  {
    assertTrue(importieren(
        zeile("Mitglieds_Nr", "1", "Vorname", "A", "Eigenschaft_Sparte",
            "Fussball"),
        zeile("Mitglieds_Nr", "2", "Vorname", "B", "Eigenschaft_Sparte",
            "Fussball"),
        zeile("Mitglieds_Nr", "3", "Vorname", "C", "Eigenschaft_Sparte", "")));

    EigenschaftGruppe gruppe = einziges(EigenschaftGruppe.class, "bezeichnung",
        "Eigenschaft_Sparte");
    assertNotNull(gruppe);
    assertNotNull(einziges(EigenschaftGruppe.class, "bezeichnung",
        "Noch nicht zugeordnet"));

    Eigenschaft fussball = einziges(Eigenschaft.class, "bezeichnung",
        "Fussball");
    assertNotNull(fussball);
    assertEquals(gruppe.getID(), fussball.getEigenschaftGruppe().getID());

    assertEquals(2, anzahl(Eigenschaften.class));
    assertNotNull(
        einziges(Eigenschaften.class, "mitglied", mitglied("A").getID()));
    assertNotNull(
        einziges(Eigenschaften.class, "mitglied", mitglied("B").getID()));
  }

  // ---- Zusatzfelder ----

  @Test
  void zusatzfelderWerdenJeDatentypUebernommen() throws Exception
  {
    Felddefinition text = createFelddefinition("hobby", Datentyp.ZEICHENFOLGE);
    Felddefinition zahl = createFelddefinition("kinder", Datentyp.GANZZAHL);
    Felddefinition tag = createFelddefinition("taufe", Datentyp.DATUM);
    Felddefinition jaNein = createFelddefinition("aktiv", Datentyp.JANEIN);
    Felddefinition geld = createFelddefinition("pfand", Datentyp.WAEHRUNG);

    assertTrue(importieren(zeile("hobby", "Schach", "kinder", "2", "taufe",
        "24.12.1980", "aktiv", "ja", "pfand", "12,50")));

    Mitglied anna = mitglied("Anna");
    assertEquals("Schach", zusatzfeld(anna, text).getFeld());
    assertEquals(Integer.valueOf(2), zusatzfeld(anna, zahl).getFeldGanzzahl());
    assertEquals("24.12.1980", datum(zusatzfeld(anna, tag).getFeldDatum()));
    assertTrue(zusatzfeld(anna, jaNein).getFeldJaNein());
    assertEquals(0, new BigDecimal("12.5")
        .compareTo(zusatzfeld(anna, geld).getFeldWaehrung()));
  }

  @Test
  void leeresJaNeinZusatzfeldBrichtAb() throws Exception
  {
    createFelddefinition("aktiv", Datentyp.JANEIN);

    ApplicationException e = assertThrows(ApplicationException.class,
        () -> importieren(zeile("aktiv", "")));

    assertEquals("Mustermann, Anna: ungültiges Datenformat aktiv: ",
        e.getMessage());
  }

  @Test
  void leereZusatzfelderBleibenLeer() throws Exception
  {
    Felddefinition zahl = createFelddefinition("kinder", Datentyp.GANZZAHL);
    Felddefinition tag = createFelddefinition("taufe", Datentyp.DATUM);
    Felddefinition geld = createFelddefinition("pfand", Datentyp.WAEHRUNG);

    assertTrue(importieren(zeile("kinder", "", "taufe", "", "pfand", "")));

    Mitglied anna = mitglied("Anna");
    assertNull(zusatzfeld(anna, zahl).getFeldGanzzahl());
    assertNull(zusatzfeld(anna, tag).getFeldDatum());
    assertNull(zusatzfeld(anna, geld).getFeldWaehrung());
  }

  // ---- Datei ----

  @Test
  void verzeichnisMitLeerzeichenWirdGelesen() throws Exception
  {
    tempDir = Files.createDirectory(tempDir.resolve("mit leerzeichen"));

    assertTrue(importieren(zeile()));

    assertNotNull(mitglied("Anna"));
  }

  @Test
  void dateiOhneDatenzeilenLoeschtBestand() throws Exception
  {
    createBestand();

    // Known defect: a file with only a header is a successful import.
    assertTrue(importieren());

    assertEquals(0, anzahl(Mitglied.class));
    assertEquals(0, anzahl(Beitragsgruppe.class));
    verify(monitor).setStatusText(
        "Import vollstaendig - Es wurden 0 Datensaetze importiert");
  }

  // ---- Weitere Zuordnungen und Randfälle ----

  @Test
  void adresstypLegtNichtMitgliedAn() throws Exception
  {
    Mitgliedstyp spender = (Mitgliedstyp) Einstellungen.getDBService()
        .createObject(Mitgliedstyp.class, null);
    spender.setBezeichnung("Spender");
    spender.setBezeichnungPlural("Spender");
    spender.store();

    assertTrue(importieren(zeile("Adresstyp", spender.getID())));

    assertEquals(spender.getID(), mitglied("Anna").getMitgliedstyp().getID());
  }

  @Test
  void nichtNumerischerAdresstypWirdMitglied() throws Exception
  {
    assertTrue(importieren(zeile("Adresstyp", "Spender")));

    assertEquals(Mitgliedstyp.MITGLIED,
        mitglied("Anna").getMitgliedstyp().getID());
    verify(monitor).log(contains("Mitgliedstyp bei: Mustermann, Anna"));
  }

  @Test
  void weitereLastschriftKuerzelWerdenErkannt() throws Exception
  {
    assertTrue(importieren(
        zeile("Mitglieds_Nr", "1", "Vorname", "A", "Zahlungsart", "Abbuchung",
            "IBAN", "DE89370400440532013000", "Mandat_Datum", "01.01.2015"),
        zeile("Mitglieds_Nr", "2", "Vorname", "B", "Zahlungsart", "BANKEINZUG",
            "IBAN", "DE89370400440532013000", "Mandat_Datum", "01.01.2015"),
        zeile("Mitglieds_Nr", "3", "Vorname", "C", "Zahlungsart", "s", "IBAN",
            "DE89370400440532013000", "Mandat_Datum", "01.01.2015")));

    assertEquals(Zahlungsweg.BASISLASTSCHRIFT,
        mitglied("A").getZahlungsweg().intValue());
    assertEquals(Zahlungsweg.BASISLASTSCHRIFT,
        mitglied("B").getZahlungsweg().intValue());
    assertEquals(Zahlungsweg.BASISLASTSCHRIFT,
        mitglied("C").getZahlungsweg().intValue());
  }

  @Test
  void lastschriftOhneMandatsdatumBrichtAb() throws Exception
  {
    ApplicationException e = assertThrows(ApplicationException.class,
        () -> importieren(zeile("Zahlungsart", "l", "IBAN",
            "DE89370400440532013000")));

    assertEquals("Bitte Datum des Mandat eingeben!", e.getMessage());
  }

  @Test
  void mandatsdatumInDerZukunftBrichtAb() throws Exception
  {
    ApplicationException e = assertThrows(ApplicationException.class,
        () -> importieren(zeile("Zahlungsart", "l", "IBAN",
            "DE89370400440532013000", "Mandat_Datum", "01.01.2099")));

    assertEquals("Datum des Mandat liegt in der Zukunft!", e.getMessage());
  }

  @Test
  void staatAlsKuerzelWirdErkannt() throws Exception
  {
    assertTrue(importieren(zeile("Staat", "at")));

    assertEquals("AT", mitglied("Anna").getStaatCode());
  }

  @Test
  void nichtNumerischerZahlungsterminBrichtNachDemLoeschenAb() throws Exception
  {
    createBestand();

    // Known defect: surfaces as a raw NumberFormatException without the
    // member or the column, after the existing stock was deleted.
    NumberFormatException e = assertThrows(NumberFormatException.class,
        () -> importieren(zeile("Zahlungstermin", "Januar")));

    assertEquals("For input string: \"Januar\"", e.getMessage());
    assertEquals(0, anzahl(Mitglied.class));
    assertEquals(1, anzahl(Beitragsgruppe.class));
  }

  @Test
  void austrittVorEintrittBrichtAb() throws Exception
  {
    ApplicationException e = assertThrows(ApplicationException.class,
        () -> importieren(zeile("Austritt", "31.12.2009")));

    assertEquals("Austritt muss nach Eintritt sein!", e.getMessage());
  }

  @Test
  void ungueltigeEmailBrichtAb() throws Exception
  {
    ApplicationException e = assertThrows(ApplicationException.class,
        () -> importieren(zeile("Email", "anna.example.org")));

    assertTrue(e.getMessage().startsWith("Ungültige Email-Adresse: "));
  }

  @Test
  void geburtsdatumInDerZukunftBrichtNurBeiPflichtfeldAb() throws Exception
  {
    assertTrue(importieren(zeile("Geburtsdatum", "01.01.2099")));
    assertEquals("01.01.2099", datum(mitglied("Anna").getGeburtsdatum()));

    Einstellungen.setEinstellung(Property.GEBURTSDATUMPFLICHT, true);

    ApplicationException e = assertThrows(ApplicationException.class,
        () -> importieren(zeile("Geburtsdatum", "01.01.2099")));

    assertEquals("Geburtsdatum liegt in der Zukunft.", e.getMessage());
  }

  @Test
  void nummerierteEigenschaftSpaltenTeilenEineGruppe() throws Exception
  {
    assertTrue(importieren(zeile("Eigenschaft_Sparte#1", "Fussball",
        "Eigenschaft_Sparte#2", "Tennis")));

    EigenschaftGruppe gruppe = einziges(EigenschaftGruppe.class, "bezeichnung",
        "Eigenschaft_Sparte");
    assertNotNull(gruppe);
    assertEquals(2, anzahl(EigenschaftGruppe.class));
    assertEquals(gruppe.getID(),
        einziges(Eigenschaft.class, "bezeichnung", "Fussball")
            .getEigenschaftGruppe().getID());
    assertEquals(gruppe.getID(),
        einziges(Eigenschaft.class, "bezeichnung", "Tennis")
            .getEigenschaftGruppe().getID());
    assertEquals(2, anzahl(Eigenschaften.class));
  }

  @Test
  void gleicherEigenschaftswertInZweiGruppenBrichtNachDemLoeschenAb()
      throws Exception
  {
    createBestand();

    // Known defect: the value is looked up without its group. The second
    // column maps to the Eigenschaft of the first group, the duplicate
    // assignment fails and the import stops after the stock was deleted.
    assertFalse(importieren(
        zeile("Eigenschaft_Sommer", "Tennis", "Eigenschaft_Winter", "Tennis")));

    // Also a known defect: the raw SQL error is shown to the user.
    verify(monitor).log(contains(
        "Datensatz unvollstaending (Eigenschaften) -> Import wird abgebrochen"));
    verify(monitor).log(contains("insert into EIGENSCHAFTEN"));
    assertNull(mitglied("Otto"));
    assertNull(einziges(Beitragsgruppe.class, "bezeichnung", "Altgruppe"));
    assertNotNull(mitglied("Anna"));
    assertEquals(1, anzahl(Eigenschaft.class));
    assertEquals("Eigenschaft_Sommer",
        einziges(Eigenschaft.class, "bezeichnung", "Tennis")
            .getEigenschaftGruppe().getBezeichnung());
    assertEquals(1, anzahl(Eigenschaften.class));
  }

  @Test
  void ungueltigeZusatzfeldwerteBrechenAb() throws Exception
  {
    createFelddefinition("taufe", Datentyp.DATUM);
    createFelddefinition("pfand", Datentyp.WAEHRUNG);

    ApplicationException datum = assertThrows(ApplicationException.class,
        () -> importieren(zeile("taufe", "Weihnachten", "pfand", "1")));
    ApplicationException waehrung = assertThrows(ApplicationException.class,
        () -> importieren(zeile("taufe", "24.12.1980", "pfand", "viel")));

    assertEquals("Mustermann, Anna : ungültiges Datumsformat taufe: Weihnachten",
        datum.getMessage());
    assertEquals("Mustermann, Anna: ungültiges Datenformat pfand: viel",
        waehrung.getMessage());
  }

  @Test
  void felddefinitionOhneSpalteInDerDateiBrichtNachDemLoeschenAb()
      throws Exception
  {
    createBestand();
    createFelddefinition("hobby", Datentyp.ZEICHENFOLGE);

    // Known defect: every Felddefinition needs a column in the file, a
    // missing one surfaces as NullPointerException after the stock was
    // deleted and the first member was stored.
    assertThrows(NullPointerException.class,
        () -> importieren(zeile("Mitglieds_Nr", "1", "Vorname", "A"),
            zeile("Mitglieds_Nr", "2", "Vorname", "B")));

    assertNull(mitglied("Otto"));
    assertNotNull(mitglied("A"));
    assertNull(mitglied("B"));
    assertEquals(1, anzahl(Mitglied.class));
  }

  @Test
  void wertInAnfuehrungszeichenWirdOhneAnfuehrungszeichenUebernommen()
      throws Exception
  {
    assertTrue(importieren(zeile("Nachname", "\"Meier; geb. Schulz\"")));

    assertEquals("Meier; geb. Schulz", mitglied("Anna").getName());
  }

  // ---- Bestand und Fehlerverhalten ----

  @Test
  void bestehenderBestandWirdErsetzt() throws Exception
  {
    createBestand();

    assertTrue(importieren(zeile()));

    assertNull(mitglied("Otto"));
    assertNull(einziges(Beitragsgruppe.class, "bezeichnung", "Altgruppe"));
    assertEquals(1, anzahl(Mitglied.class));
    assertEquals(1, anzahl(Beitragsgruppe.class));
  }

  @Test
  void abhaengigeDatenDesBestandsWerdenGeloescht() throws Exception
  {
    Mitglied otto = createBestand();
    Felddefinition feld = createFelddefinition("hobby", Datentyp.ZEICHENFOLGE);

    Wiedervorlage wiedervorlage = (Wiedervorlage) Einstellungen.getDBService()
        .createObject(Wiedervorlage.class, null);
    wiedervorlage.setMitglied(Integer.valueOf(otto.getID()));
    wiedervorlage.setDatum(new Date());
    wiedervorlage.setVermerk("anrufen");
    wiedervorlage.store();

    Sollbuchung sollbuchung = (Sollbuchung) Einstellungen.getDBService()
        .createObject(Sollbuchung.class, null);
    sollbuchung.setMitglied(otto);
    sollbuchung.setZahler(otto);
    sollbuchung.setDatum(new Date());
    sollbuchung.setZweck1("Beitrag");
    sollbuchung.setZahlungsweg(Zahlungsweg.ÜBERWEISUNG);
    sollbuchung.setBetrag(new BigDecimal("10.00"));
    sollbuchung.store();

    Zusatzfelder zusatzfeld = (Zusatzfelder) Einstellungen.getDBService()
        .createObject(Zusatzfelder.class, null);
    zusatzfeld.setMitglied(Integer.parseInt(otto.getID()));
    zusatzfeld.setFelddefinition(Integer.parseInt(feld.getID()));
    zusatzfeld.setFeld("Angeln");
    zusatzfeld.store();

    EigenschaftGruppe gruppe = (EigenschaftGruppe) Einstellungen.getDBService()
        .createObject(EigenschaftGruppe.class, null);
    gruppe.setName("sparte");
    gruppe.setBezeichnung("Sparte");
    gruppe.setPflicht(false);
    gruppe.setMax1(false);
    gruppe.store();

    Eigenschaft eigenschaft = (Eigenschaft) Einstellungen.getDBService()
        .createObject(Eigenschaft.class, null);
    eigenschaft.setName("tennis");
    eigenschaft.setBezeichnung("Tennis");
    eigenschaft.setEigenschaftGruppe(Long.valueOf(gruppe.getID()));
    eigenschaft.store();

    Eigenschaften zuordnung = (Eigenschaften) Einstellungen.getDBService()
        .createObject(Eigenschaften.class, null);
    zuordnung.setMitglied(otto.getID());
    zuordnung.setEigenschaft(eigenschaft.getID());
    zuordnung.store();

    createSpendenbescheinigung(null);

    assertTrue(importieren(zeile("Mitglieds_Nr", "100", "hobby", "Schach")));

    assertNull(mitglied("Otto"));
    assertEquals(0, anzahl(Wiedervorlage.class));
    assertEquals(0, anzahl(Sollbuchung.class));
    assertEquals(0, anzahl(Spendenbescheinigung.class));
    assertEquals(0, anzahl(Eigenschaften.class));
    assertEquals(0, anzahl(Eigenschaft.class));
    assertNull(einziges(EigenschaftGruppe.class, "bezeichnung", "Sparte"));
    // Felddefinitionen are kept, only their values are replaced.
    assertEquals(1, anzahl(Felddefinition.class));
    assertEquals(1, anzahl(Zusatzfelder.class));
    assertEquals("Schach", zusatzfeld(mitglied("Anna"), feld).getFeld());
  }

  @Test
  void fehlerBeimLoeschenWirdVerschlucktUndImportLaeuftWeiter()
      throws Exception
  {
    createBestand();
    // A sent Spendenbescheinigung refuses its deletion.
    createSpendenbescheinigung(new Date());

    // Known defect: the failed deletion is only logged. Everything deleted
    // after the Spendenbescheinigungen stays and the import is added on top.
    assertTrue(importieren(zeile("Mitglieds_Nr", "100")));

    assertEquals(1, anzahl(Spendenbescheinigung.class));
    assertNotNull(mitglied("Otto"));
    assertNotNull(mitglied("Anna"));
    assertEquals(2, anzahl(Mitglied.class));
    assertEquals(2, anzahl(Beitragsgruppe.class));
    verify(monitor, never()).log(anyString());
  }

  @Test
  void fehlerImZusatzfeldBrichtNachTeilimportAb() throws Exception
  {
    createBestand();
    Felddefinition feld = createFelddefinition("kinder", Datentyp.GANZZAHL);

    ApplicationException e = assertThrows(ApplicationException.class,
        () -> importieren(
            zeile("Mitglieds_Nr", "1", "Vorname", "A", "kinder", "2"),
            zeile("Mitglieds_Nr", "2", "Vorname", "B", "kinder", "zwei"),
            zeile("Mitglieds_Nr", "3", "Vorname", "C", "kinder", "1")));

    assertEquals("Mustermann, B: ungültiges Datenformat kinder: zwei",
        e.getMessage());
    // Known defect: no rollback. The member of the invalid row is already
    // stored, only its Zusatzfeld and all following rows are missing.
    assertNull(mitglied("Otto"));
    assertNotNull(mitglied("A"));
    assertNotNull(mitglied("B"));
    assertNull(zusatzfeld(mitglied("B"), feld));
    assertNull(mitglied("C"));
  }

  @Test
  void doppelteMitgliedsnummerBrichtNachTeilimportAb() throws Exception
  {
    createBestand();

    // Known defect: surfaces as a raw database error including the SQL.
    RemoteException e = assertThrows(RemoteException.class,
        () -> importieren(zeile("Mitglieds_Nr", "5", "Vorname", "A"),
            zeile("Mitglieds_Nr", "5", "Vorname", "B")));

    assertTrue(e.getMessage().contains("insert into MITGLIED"));
    assertNull(mitglied("Otto"));
    assertNotNull(mitglied("A"));
    assertNull(mitglied("B"));
  }

  @Test
  void doppelteExterneMitgliedsnummerBrichtNachTeilimportAb() throws Exception
  {
    createBestand();
    Einstellungen.setEinstellung(Property.EXTERNEMITGLIEDSNUMMER, true);

    ApplicationException e = assertThrows(ApplicationException.class,
        () -> importieren(zeile("Mitglieds_Nr", "A-1", "Vorname", "A"),
            zeile("Mitglieds_Nr", "A-1", "Vorname", "B")));

    assertEquals(
        "Die externe Mitgliedsnummer wird bereits verwendet für Mitglied : Mustermann, A",
        e.getMessage());
    assertNull(mitglied("Otto"));
    assertNotNull(mitglied("A"));
    assertNull(mitglied("B"));
  }

  @Test
  void gleicheBeitragsartMitVerschiedenenBetraegenNimmtLetztenBetrag()
      throws Exception
  {
    // Known defect: conflicting amounts are not reported.
    assertTrue(importieren(
        zeile("Mitglieds_Nr", "1", "Vorname", "A", "Beitrag_1", "50"),
        zeile("Mitglieds_Nr", "2", "Vorname", "B", "Beitrag_1", "60")));

    assertEquals(1, anzahl(Beitragsgruppe.class));
    assertEquals(0, new BigDecimal("60")
        .compareTo(mitglied("A").getBeitragsgruppe().getBetrag()));
    verify(monitor, never()).log(anyString());
  }

  @Test
  void fehlendeBeitragsangabenBrechenVorDemLoeschenAb() throws Exception
  {
    createBestand();

    assertFalse(importieren(
        zeile("Mitglieds_Nr", "1", "Vorname", "A", "Beitragsart_1", ""),
        zeile("Mitglieds_Nr", "2", "Vorname", "B", "Beitrag_1", "")));

    verify(monitor).log("Mustermann, A: keine Angaben zur Beitragsart_1");
    verify(monitor).log("Mustermann, B: keine Angaben zum Beitrag_1");
    verify(monitor).log("Abbruch");
    assertNotNull(mitglied("Otto"));
    assertEquals(1, anzahl(Mitglied.class));
  }

  @Test
  void nichtNumerischerBeitragBrichtNachDemLoeschenAb() throws Exception
  {
    createBestand();

    assertThrows(ApplicationException.class,
        () -> importieren(zeile("Beitrag_1", "fuenfzig")));

    // Known defect: the existing stock is already deleted when the amount is
    // parsed.
    assertEquals(0, anzahl(Mitglied.class));
    assertEquals(0, anzahl(Beitragsgruppe.class));
  }

  @Test
  void ungueltigesDatumBrichtNachDemLoeschenAb() throws Exception
  {
    createBestand();

    assertFalse(importieren(
        zeile("Mitglieds_Nr", "1", "Vorname", "A"), zeile("Mitglieds_Nr", "2",
            "Vorname", "B", "Geburtsdatum", "1980-02-01"),
        zeile("Mitglieds_Nr", "3", "Vorname", "C")));

    verify(monitor).log(contains("Unsupported Date Format 1980-02-01"));
    // Known defect: no rollback. The old stock is gone and the file is only
    // imported up to the invalid row.
    assertNull(mitglied("Otto"));
    assertNotNull(mitglied("A"));
    assertNull(mitglied("B"));
    assertNull(mitglied("C"));
    assertEquals(1, anzahl(Mitglied.class));
  }
}
