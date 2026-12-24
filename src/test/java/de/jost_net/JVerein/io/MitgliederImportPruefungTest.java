package de.jost_net.JVerein.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.MockedConstruction;

import de.jost_net.JVerein.Einstellungen;
import de.jost_net.JVerein.Einstellungen.Property;
import de.jost_net.JVerein.gui.dialogs.ImportMeldungenDialog;
import de.jost_net.JVerein.gui.dialogs.ImportTrefferDialog;
import de.jost_net.JVerein.gui.dialogs.ImportTrefferDialog.Auswahl;
import de.jost_net.JVerein.keys.ArtBeitragsart;
import de.jost_net.JVerein.keys.Beitragsmodel;
import de.jost_net.JVerein.keys.Datentyp;
import de.jost_net.JVerein.keys.SepaMandatIdSource;
import de.jost_net.JVerein.keys.Zahlungsweg;
import de.jost_net.JVerein.rmi.Beitragsgruppe;
import de.jost_net.JVerein.rmi.Felddefinition;
import de.jost_net.JVerein.rmi.Mitglied;
import de.jost_net.JVerein.server.AbstractH2Test;
import de.jost_net.JVerein.util.Datum;
import de.willuhn.datasource.rmi.DBIterator;
import de.willuhn.util.ApplicationException;
import de.willuhn.util.ProgressMonitor;

/** Prüft die Meldungen, bevor der Import etwas speichert. */
class MitgliederImportPruefungTest extends AbstractH2Test
{
  @TempDir
  Path ordner;

  private MockedConstruction<ImportMeldungenDialog> dialog;

  /** Antwort auf "Trotzdem importieren" */
  private boolean weiter = true;

  /** Hinweise, die der Dialog angezeigt hat */
  private final List<String> hinweise = new ArrayList<>();

  private MockedConstruction<ImportTrefferDialog> frage;

  /** Antwort auf die Frage, ob vorhandene Mitglieder aktualisiert werden */
  private Auswahl auswahl = Auswahl.AKTUALISIEREN;

  /** Mitglieder und Ursache, die in der Frage standen */
  private final List<ImportTreffer> gefragt = new ArrayList<>();

  private String ursache = "";

  private ProgressMonitor monitor;

  @BeforeEach
  void setUp() throws Exception
  {
    monitor = mock(ProgressMonitor.class);
    dialog = mockConstruction(ImportMeldungenDialog.class, (d, context) -> {
      ((List<?>) context.arguments().get(0))
          .forEach(m -> hinweise.add(m.toString()));
      when(d.open()).thenAnswer(i -> weiter);
    });
    frage = mockConstruction(ImportTrefferDialog.class, (d, context) -> {
      ((List<?>) context.arguments().get(0))
          .forEach(t -> gefragt.add((ImportTreffer) t));
      ursache = (String) context.arguments().get(1);
      when(d.open()).thenAnswer(i -> auswahl);
    });
    Einstellungen.setEinstellung(Property.EXTERNEMITGLIEDSNUMMER, false);
    Einstellungen.setEinstellung(Property.EINTRITTSDATUMPFLICHT, false);
    Einstellungen.setEinstellung(Property.GEBURTSDATUMPFLICHT, false);
    Einstellungen.setEinstellung(Property.INDIVIDUELLEBEITRAEGE, false);
    Einstellungen.setEinstellung(Property.ZAHLUNGSWEG, Zahlungsweg.ÜBERWEISUNG);
    Einstellungen.setEinstellung(Property.BEITRAGSMODEL,
        Beitragsmodel.GLEICHERTERMINFUERALLE.getKey());
    Einstellungen.setEinstellung(Property.SEPAMANDATIDSOURCE,
        SepaMandatIdSource.DBID);
    Beitragsgruppe bg = Einstellungen.getDBService()
        .createObject(Beitragsgruppe.class, null);
    bg.setBezeichnung("Aktiv");
    bg.setBeitragsArt(ArtBeitragsart.NORMAL.getKey());
    bg.setBetrag(new BigDecimal("50.00"));
    bg.setHasAltersstaffel(false);
    bg.store();
  }

  @AfterEach
  void tearDown()
  {
    dialog.close();
    frage.close();
  }

  private void importiere(String text, String gespeichertAls, String encoding)
      throws Exception
  {
    File file = Files.write(ordner.resolve("mitglieder.csv"),
        text.getBytes(Charset.forName(gespeichertAls))).toFile();
    new MitgliederImport().doImport(null, null, file, encoding, monitor);
  }

  private void importiere(String text) throws Exception
  {
    importiere(text, "UTF-8", "UTF-8");
  }

  /** Alle Fehler als Text. Gespeichert werden darf dabei nichts. */
  private List<String> fehler(String text) throws Exception
  {
    int vorher = mitglieder().size();
    ImportPruefungException e = assertThrows(ImportPruefungException.class,
        () -> importiere(text));
    assertEquals(vorher, mitglieder().size());
    return e.getMeldungen().stream().filter(ImportMeldung::fehler)
        .map(ImportMeldung::toString).toList();
  }

  private void einFehler(String text, String anfang) throws Exception
  {
    List<String> fehler = fehler(text);
    assertEquals(1, fehler.size(), fehler.toString());
    assertTrue(fehler.get(0).startsWith(anfang), fehler.get(0));
  }

  private void einHinweis(String text, String anfang) throws Exception
  {
    importiere(text);
    assertEquals(1, hinweise.size(), hinweise.toString());
    assertTrue(hinweise.get(0).startsWith(anfang), hinweise.get(0));
  }

  private List<Mitglied> mitglieder() throws Exception
  {
    List<Mitglied> ergebnis = new ArrayList<>();
    DBIterator<Mitglied> it = Einstellungen.getDBService()
        .createList(Mitglied.class);
    while (it.hasNext())
    {
      ergebnis.add(it.next());
    }
    return ergebnis;
  }

  private void zusatzfeld(String name, int typ) throws Exception
  {
    Felddefinition f = Einstellungen.getDBService()
        .createObject(Felddefinition.class, null);
    f.setName(name);
    f.setLabel(name);
    f.setDatentyp(typ);
    f.setLaenge(50);
    f.store();
  }

  // ---- Gesammelte Meldungen ----

  @Test
  void alleFehlerWerdenAufEinmalGemeldet() throws Exception
  {
    List<String> fehler = fehler("""
        name;vorname;beitragsgruppe;geburtsdatum;email
        Muster;Anna;Aktiv;31.02.1980;anna
        ;;;;
        Muster;;Aktiv;31.02.85;
        Muster;Carla;Aktiv;01.02.1985;carla@example.org""");

    assertEquals(4, fehler.size(), fehler.toString());
    assertTrue(fehler.get(0).startsWith(
        "Zeile 2, Spalte geburtsdatum (D), Wert \"31.02.1980\": Diesen Tag gibt es"));
    assertTrue(fehler.get(1)
        .startsWith("Zeile 2, Spalte email (E), Wert \"anna\": "));
    assertTrue(fehler.get(2)
        .startsWith("Zeile 4, Spalte vorname (B): Die Zelle ist leer"));
    assertTrue(fehler.get(3).startsWith(
        "Zeile 4, Spalte geburtsdatum (D), Wert \"31.02.85\": Diesen Tag gibt es"));
    verify(monitor).log(contains("Zeile 4, Spalte vorname (B)"));
  }

  @Test
  void meldungNenntAnzahlUndErstenFehler() throws Exception
  {
    ApplicationException e = assertThrows(ApplicationException.class,
        () -> importiere("""
            name;vorname;beitragsgruppe
            ;Anna;Aktiv
            Muster;;Aktiv"""));

    assertTrue(e.getMessage().startsWith("Import abgebrochen, nichts "
        + "gespeichert. 2 Fehler, der erste: Zeile 2, Spalte name (A)"),
        e.getMessage());
  }

  // ---- Spalten ----

  @Test
  void fehlendeSpaltenWerdenBeimNamenGenannt() throws Exception
  {
    Einstellungen.setEinstellung(Property.EINTRITTSDATUMPFLICHT, true);

    List<String> fehler = fehler("""
        name;ort;zahlungsweg
        Muster;Hof;2
        Meier;Ulm;1""");

    assertEquals(5, fehler.size(), fehler.toString());
    for (String spalte : List.of("vorname", "beitragsgruppe", "eintritt"))
    {
      assertTrue(fehler.stream().anyMatch(f -> f.startsWith("Zeile 1, Spalte "
          + spalte + ": Diese Spalte fehlt in der Datei. Sie wird gebraucht "
          + "für Zeile 2, 3.")), spalte + " in " + fehler);
    }
    for (String spalte : List.of("mandatdatum", "iban"))
    {
      assertTrue(fehler.stream().anyMatch(f -> f.startsWith("Zeile 1, Spalte "
          + spalte + ": Diese Spalte fehlt in der Datei. Sie wird gebraucht "
          + "für Zeile 3. Pflichtfeld bei Zahlungsweg Basislastschrift")),
          spalte + " in " + fehler);
    }
  }

  @ParameterizedTest
  @CsvSource({ "e-mail,email", "Straße,strasse", "geburtsdatm,geburtsdatum",
      "Telefon privat,telefonprivat" })
  void unbekannteSpalteNenntDieGemeinte(String spalte, String gemeint)
      throws Exception
  {
    einHinweis("name;vorname;beitragsgruppe;" + spalte + "\nMuster;Anna;Aktiv;x",
        "Zeile 1, Spalte " + spalte + " (D): Diese Spalte kennt der Import "
            + "nicht, ihr Inhalt wird nicht übernommen. Ist \"" + gemeint
            + "\" gemeint?");
  }

  @Test
  void fehlendesZusatzfeldWirdGemeldet() throws Exception
  {
    einHinweis("""
        name;vorname;beitragsgruppe;zusatzfeld_lizenz
        Muster;Anna;Aktiv;x""", "Zeile 1, Spalte zusatzfeld_lizenz (D): ");
    assertTrue(hinweise.get(0).contains("Das Zusatzfeld muss vor dem Import"));
  }

  @Test
  void doppelteSpalteIstEinFehler() throws Exception
  {
    einFehler("""
        name;vorname;beitragsgruppe;Name
        Muster;Anna;Aktiv;x""",
        "Zeile 1, Spalte Name (D): Diese Spalte kommt mehrfach vor.");
  }

  @Test
  void leereSpaltenAmEndeStoerenNicht() throws Exception
  {
    importiere("""
        name;vorname;beitragsgruppe;;
        Muster;Anna;Aktiv;;
        ;;;;""");

    assertEquals(1, mitglieder().size());
    assertEquals(List.of(), hinweise);
  }

  @Test
  void falschesTrennzeichenWirdErkannt() throws Exception
  {
    einFehler("""
        name,vorname,beitragsgruppe
        Muster,Anna,Aktiv""",
        "Zeile 1, Wert \"name,vorname,beitragsgruppe\": In der Kopfzeile "
            + "stehen keine durch Semikolon getrennten Spalten.");
  }

  @Test
  void dateiOhneKopfzeileWirdErkannt() throws Exception
  {
    einFehler("""
        Muster;Anna;Aktiv
        Muster;Berta;Aktiv""",
        "Zeile 1, Wert \"Muster;Anna;Aktiv\": Keine einzige Spalte ist bekannt.");
  }

  @Test
  void dateiOhneMitgliederIstEinFehler() throws Exception
  {
    einFehler("name;vorname;beitragsgruppe\n;;\n",
        "Unter der Kopfzeile stehen keine Mitglieder.");
  }

  @Test
  void anfuehrungszeichenOhneEndeNenntDieZeile() throws Exception
  {
    einFehler("""
        name;vorname;beitragsgruppe
        Muster;Anna;Aktiv
        Muster;"Berta;Aktiv""", "Zeile 3, Spalte B: ");
  }

  @Test
  void zusaetzlichesSemikolonIstEinFehler() throws Exception
  {
    List<String> fehler = fehler("""
        name;vorname;beitragsgruppe;ort
        Muster;Anna;Aktiv;Hof
        Muster;Berta;genannt B;Aktiv;Ulm""");

    assertTrue(fehler.get(0).startsWith(
        "Zeile 3: Die Zeile hat 5 Werte, die Kopfzeile nur 4 Spalten."));
  }

  @Test
  void zuKurzeZeileIstEinHinweis() throws Exception
  {
    einHinweis("""
        name;vorname;beitragsgruppe;ort
        Muster;Anna;Aktiv;Hof
        Muster;Berta;Aktiv""",
        "Zeile 3: Die Zeile hat nur 3 von 4 Werten.");
    assertEquals(2, mitglieder().size());
  }

  // ---- Einzelne Werte ----

  @ParameterizedTest
  @CsvSource({ "geburtsdatum,1985-12-24", "geburtsdatum,01.01.2999",
      "eintritt,29.02.2023", "austritt,45000",
      "austritt,31.2.20", "geschlecht,x", "personenart,z", "adresstyp,99",
      "adresstyp,Mitglied", "zahlungsweg,Lastschrift", "zahlungsweg,9",
      "staat,Entenhausen", "iban,DE02120300000000202052",
      "iban,'1,20301E+21'", "bic,XX", "email,anna@", "mandatdatum,31.04.2020",
      "mandatversion,eins", "handy,'4,91712E+11'" })
  void falscherWertNenntZeileSpalteUndWert(String spalte, String wert)
      throws Exception
  {
    einFehler("name;vorname;beitragsgruppe;" + spalte
        + "\nMuster;Anna;Aktiv;\nMuster;Berta;Aktiv;" + wert,
        "Zeile 3, Spalte " + spalte + " (D), Wert \"" + wert + "\": ");
  }

  @ParameterizedTest
  @CsvSource({ "plz,1067", "telefonprivat,Lastschrift",
      "geburtsdatum,01.01.1899", "ort,K�ln", "ort,KÃ¶ln", "ort,K?ln" })
  void auffaelligerWertIstEinHinweis(String spalte, String wert)
      throws Exception
  {
    einHinweis("name;vorname;beitragsgruppe;" + spalte
        + "\nMuster;Anna;Aktiv;" + wert,
        "Zeile 2, Spalte " + spalte + " (D), Wert \"" + wert + "\": ");
    assertEquals(1, mitglieder().size());
  }

  @ParameterizedTest
  @CsvSource({ "ort,São Paulo", "ort,Kłodzko", "plz,01067",
      "telefonprivat,0221 / 47 11 (p)", "geburtsdatum,1.2.1985" })
  void richtigerWertGibtKeinenHinweis(String spalte, String wert)
      throws Exception
  {
    importiere("name;vorname;beitragsgruppe;" + spalte
        + "\nMuster;Anna;Aktiv;" + wert);

    assertEquals(List.of(), hinweise);
    assertEquals(1, mitglieder().size());
  }

  @Test
  void zusatzfelderWerdenNachDatentypGeprueft() throws Exception
  {
    zusatzfeld("frist", Datentyp.DATUM);
    zusatzfeld("jahr", Datentyp.GANZZAHL);
    zusatzfeld("papier", Datentyp.JANEIN);
    zusatzfeld("kosten", Datentyp.WAEHRUNG);

    List<String> fehler = fehler("""
        name;vorname;beitragsgruppe;zusatzfeld_frist;zusatzfeld_jahr;zusatzfeld_papier;zusatzfeld_kosten
        Muster;Anna;Aktiv;30.02.2027;MMXX;vielleicht;12 Euro
        Muster;Berta;Aktiv;28.02.2027;2027;ja;12,50""");

    assertEquals(4, fehler.size(), fehler.toString());
    assertTrue(fehler.stream().allMatch(f -> f.startsWith("Zeile 2, Spalte "
        + "zusatzfeld_")), fehler.toString());
  }

  @Test
  void zuLangerTextIstEinFehler() throws Exception
  {
    zusatzfeld("notiz", Datentyp.ZEICHENFOLGE);

    List<String> fehler = fehler(
        "name;vorname;beitragsgruppe;handy;zusatzfeld_notiz\nMuster;Anna;Aktiv;"
            + "0171 1234567 (nur abends nach 18 Uhr);" + "x".repeat(2000));

    assertEquals(2, fehler.size(), fehler.toString());
    assertTrue(fehler.stream().anyMatch(f -> f.startsWith("Zeile 2, Spalte "
        + "handy (D)") && f.contains("mit 37 Zeichen zu lang")),
        fehler.toString());
    assertTrue(fehler.stream().anyMatch(
        f -> f.startsWith("Zeile 2, Spalte zusatzfeld_notiz (E)")),
        fehler.toString());
  }

  @Test
  void austrittVorEintrittUndSterbetagOhneAustritt() throws Exception
  {
    List<String> fehler = fehler("""
        name;vorname;beitragsgruppe;eintritt;austritt;sterbetag
        Muster;Anna;Aktiv;01.01.2020;31.12.2019;
        Muster;Berta;Aktiv;01.01.2020;;31.12.2021""");

    assertEquals(2, fehler.size(), fehler.toString());
    assertTrue(fehler.get(0).startsWith("Zeile 2, Spalte austritt (E)"));
    assertTrue(fehler.get(1).startsWith("Zeile 3, Spalte sterbetag (F)"));
  }

  @Test
  void externeNummerMussEindeutigSein() throws Exception
  {
    Einstellungen.setEinstellung(Property.EXTERNEMITGLIEDSNUMMER, true);
    importiere("""
        name;vorname;beitragsgruppe;externemitgliedsnummer
        Muster;Anna;Aktiv;M1""");

    List<String> fehler = fehler("""
        name;vorname;beitragsgruppe;externemitgliedsnummer
        Muster;Berta;Aktiv;M1
        Muster;Carla;Aktiv;M2
        Muster;Dora;Aktiv;M2
        Muster;Emil;Aktiv;""");

    assertEquals(3, fehler.size(), fehler.toString());
    assertTrue(fehler.get(0).contains("hat schon ein anderes Mitglied"));
    assertTrue(fehler.get(1).contains("steht schon in Zeile 3"));
    assertTrue(fehler.get(2).startsWith("Zeile 5, "));
  }

  // ---- Vorhandene Fehler im Import ----

  @Test
  void leererIndividuellerBeitragBrichtNichtAb() throws Exception
  {
    Einstellungen.setEinstellung(Property.INDIVIDUELLEBEITRAEGE, true);

    importiere("""
        name;vorname;beitragsgruppe;individuellerbeitrag
        Muster;Anna;Aktiv;
        Muster;Berta;Aktiv;12,50""");

    assertNull(mitglieder().get(0).getIndividuellerBeitrag());
    assertEquals(0, new BigDecimal("12.50")
        .compareTo(mitglieder().get(1).getIndividuellerBeitrag()));
  }

  @Test
  void zahlungsrhythmusAlsText() throws Exception
  {
    Einstellungen.setEinstellung(Property.BEITRAGSMODEL,
        Beitragsmodel.MONATLICH12631.getKey());

    importiere("""
        name;vorname;beitragsgruppe;zahlungsrhythmus
        Muster;Anna;Aktiv;Monatlich""");

    assertEquals(1, mitglieder().get(0).getZahlungsrhythmus().getKey());
  }

  @Test
  void ungueltigeKuendigungUndSterbetagWarnenNur() throws Exception
  {
    importiere("""
        name;vorname;beitragsgruppe;kuendigung;sterbetag
        Muster;Anna;Aktiv;bald;31.02.2020""");

    assertEquals(2, hinweise.size(), hinweise.toString());
    assertTrue(hinweise.get(0).startsWith("Zeile 2, Spalte kuendigung (D), "
        + "Wert \"bald\": Das ist kein gültiges Datum, der Wert wird nicht "
        + "übernommen."), hinweise.get(0));
    assertTrue(hinweise.get(1).startsWith("Zeile 2, Spalte sterbetag (E), "
        + "Wert \"31.02.2020\": "), hinweise.get(1));
    assertNull(mitglieder().get(0).getKuendigung());
    assertNull(mitglieder().get(0).getSterbetag());
  }

  @Test
  void ungueltigeKuendigungLaesstDenAltenWertStehen() throws Exception
  {
    String kopf = "name;vorname;beitragsgruppe;geburtsdatum;kuendigung\n";
    importiere(kopf + "Muster;Anna;Aktiv;01.02.1985;01.02.2026");
    importiere(kopf + "Muster;Anna;Aktiv;01.02.1985;bald");

    assertEquals(1, mitglieder().size());
    assertEquals(Datum.toDate("01.02.2026"),
        mitglieder().get(0).getKuendigung());
  }

  @Test
  void zweistelligesJahrWirdErgaenztUndGemeldet() throws Exception
  {
    zusatzfeld("frist", Datentyp.DATUM);
    importiere("""
        name;vorname;beitragsgruppe;geburtsdatum;zusatzfeld_frist
        Muster;Anna;Aktiv;01.02.85;31.12.27""");

    assertEquals(Datum.toDate("01.02.1985"),
        mitglieder().get(0).getGeburtsdatum());
    assertEquals(List.of(
        "Zeile 2, Spalte geburtsdatum (D), Wert \"01.02.85\": Das Jahr hat "
            + "nur zwei Stellen. Übernommen wird 01.02.1985.",
        "Zeile 2, Spalte zusatzfeld_frist (E), Wert \"31.12.27\": Das Jahr "
            + "hat nur zwei Stellen. Übernommen wird 31.12.2027."),
        hinweise);
  }

  @Test
  void vorhandenesMitgliedWirdAuchMitZweistelligemJahrErkannt()
      throws Exception
  {
    importiere(ANNA);
    importiere(ANNA.replace("1985;Hof", "85;Ulm"));

    assertEquals(1, gefragt.size());
    assertEquals(1, hinweise.size(), hinweise.toString());
    assertEquals(1, mitglieder().size());
    assertEquals("Ulm", anna().getOrt());
    assertEquals(Datum.toDate("01.02.1985"), anna().getGeburtsdatum());
  }

  // ---- Doppelte Mitglieder ----

  private static final String ANNA = """
      name;vorname;beitragsgruppe;geburtsdatum;ort
      Muster;Anna;Aktiv;01.02.1985;Hof
      """;

  private Mitglied anna() throws Exception
  {
    return mitVorname("Anna");
  }

  private Mitglied mitVorname(String vorname) throws Exception
  {
    for (Mitglied m : mitglieder())
    {
      if (vorname.equals(m.getVorname()))
      {
        return m;
      }
    }
    throw new AssertionError(vorname + " fehlt");
  }

  @Test
  void zweiterImportFragtUndAktualisiert() throws Exception
  {
    importiere(ANNA);
    assertEquals(List.of(), gefragt);
    String id = anna().getID();

    importiere(ANNA.replace("Hof", "Ulm") + "Muster;Berta;Aktiv;;Bonn");

    assertEquals(List.of(
        new ImportTreffer(2, id, "Muster, Anna, geboren am 01.02.1985")),
        gefragt);
    assertTrue(ursache.startsWith("Die Spalte id fehlt in der Datei. Nur "
        + "an der ID erkennt der Import ein vorhandenes Mitglied"), ursache);
    assertTrue(ursache.contains("aus Zeile 2."), ursache);
    assertEquals(List.of(), hinweise);
    assertEquals(2, mitglieder().size());
    assertEquals("Ulm", anna().getOrt());
    assertEquals(id, anna().getID());
  }

  @Test
  void vorhandeneKoennenDoppeltAngelegtWerden() throws Exception
  {
    importiere(ANNA);
    auswahl = Auswahl.NEU_ANLEGEN;
    importiere(ANNA);

    assertEquals(List.of(), hinweise);
    assertEquals(2, mitglieder().size());
  }

  @Test
  void abbruchDerFrageSpeichertNichts() throws Exception
  {
    importiere(ANNA);
    auswahl = Auswahl.ABBRECHEN;
    ApplicationException e = assertThrows(ApplicationException.class,
        () -> importiere(ANNA.replace("Hof", "Ulm")));

    assertTrue(e.getMessage().contains("Spalte id"), e.getMessage());
    assertEquals(1, mitglieder().size());
    assertEquals("Hof", anna().getOrt());
  }

  @Test
  void leereIdNenntDieSpalte() throws Exception
  {
    importiere(ANNA);
    importiere("""
        id;name;vorname;geburtsdatum;ort
        ;Muster;Anna;1.2.1985;Ulm""");

    // Zum Aktualisieren braucht es keine Beitragsgruppe
    assertTrue(ursache.startsWith("In der Spalte id fehlt die ID"), ursache);
    assertEquals("Ulm", anna().getOrt());
    assertEquals("Aktiv", anna().getBeitragsgruppe().getBezeichnung());
  }

  @Test
  void ohneGeburtsdatumWirdNurGewarnt() throws Exception
  {
    String text = """
        name;vorname;beitragsgruppe
        Muster;Anna;Aktiv""";
    importiere(text);
    importiere(text);

    assertEquals(List.of(), gefragt);
    assertEquals(2, hinweise.size(), hinweise.toString());
    assertTrue(hinweise.get(0).startsWith("Zeile 1, Spalte id: Die Spalte id "
        + "fehlt in der Datei."), hinweise.get(0));
    assertTrue(hinweise.get(1).contains("Ohne Geburtsdatum ist nicht sicher"),
        hinweise.get(1));
    assertEquals(2, mitglieder().size());
  }

  @Test
  void mehrereTrefferNennenAlleIds() throws Exception
  {
    importiere(ANNA);
    auswahl = Auswahl.NEU_ANLEGEN;
    importiere(ANNA);
    gefragt.clear();
    importiere(ANNA);

    assertEquals(List.of(), gefragt);
    assertTrue(hinweise.get(1).contains("Es gibt dort 2 davon."),
        hinweise.toString());
    for (Mitglied m : mitglieder().subList(0, 2))
    {
      assertTrue(hinweise.get(1).contains(m.getID()), hinweise.get(1));
    }
  }

  @Test
  void mehrfachInDerDateiWirdNichtZugeordnet() throws Exception
  {
    importiere(ANNA);
    importiere(ANNA + "Muster;Anna;Aktiv;01.02.1985;Ulm");

    assertEquals(List.of(), gefragt);
    assertTrue(hinweise.stream()
        .anyMatch(h -> h.contains("In der Datei steht es mehrfach.")),
        hinweise.toString());
  }

  @Test
  void mitgliedMitIdInAndererZeileWirdNichtZugeordnet() throws Exception
  {
    importiere(ANNA);
    try (var ueberschreiben = mockConstruction(
        de.willuhn.jameica.gui.dialogs.YesNoDialog.class,
        (d, c) -> when(d.open()).thenReturn(true)))
    {
      importiere("""
          id;name;vorname;beitragsgruppe;geburtsdatum
          ;Muster;Anna;Aktiv;01.02.1985
          %s;Meier;Anna;Aktiv;01.02.1985""".formatted(anna().getID()));
    }

    assertEquals(List.of(), gefragt);
    assertTrue(hinweise.stream()
        .anyMatch(h -> h.contains("Es wird schon in Zeile 3 geändert.")),
        hinweise.toString());
  }

  @Test
  void verweiseAufErkannteMitgliederBleibenErhalten() throws Exception
  {
    Einstellungen.setEinstellung(Property.ABWEICHENDEZAHLER, true);
    importiere(ANNA);
    importiere("""
        id;name;vorname;beitragsgruppe;geburtsdatum;abweichende_zahlerid
        -1;Muster;Anna;Aktiv;01.02.1985;
        ;Muster;Berta;Aktiv;03.04.1990;-1""");

    assertEquals(2, mitglieder().size());
    assertEquals(anna().getID(),
        String.valueOf(mitVorname("Berta").getAbweichenderZahlerID()));
  }

  @Test
  void fehlerInDerDateiKommenVorDerFrage() throws Exception
  {
    importiere(ANNA);
    List<String> fehler = fehler(
        ANNA + "Muster;Berta;Aktiv;31.02.1985;Ulm");

    assertEquals(1, fehler.size(), fehler.toString());
    assertEquals(List.of(), gefragt);
  }

  @Test
  void falschesEncodingAktualisiertNichts() throws Exception
  {
    importiere(ANNA);
    weiter = false;
    assertThrows(ApplicationException.class,
        () -> importiere(ANNA.replace("Hof", "Übungshausen"), "windows-1252",
            "UTF-8"));

    assertEquals(List.of(), gefragt);
    assertTrue(hinweise.get(0).contains("Encoding"), hinweise.toString());
    assertEquals("Hof", anna().getOrt());
  }

  @Test
  void leereZelleNenntDenWertDerGeloeschtWird() throws Exception
  {
    zusatzfeld("lizenz", Datentyp.ZEICHENFOLGE);
    importiere("""
        name;vorname;beitragsgruppe;geburtsdatum;ort;geschlecht;email;zusatzfeld_lizenz
        Muster;Anna;Aktiv;01.02.1985;Hof;w;a@example.org;4711""");
    weiter = false;
    assertThrows(ApplicationException.class, () -> importiere("""
        name;vorname;beitragsgruppe;geburtsdatum;ort;geschlecht;email;zusatzfeld_lizenz
        Muster;Anna;Aktiv;01.02.1985;;;;"""));

    // Eine leere E-Mail-Adresse lässt der Import unverändert
    assertEquals(List.of(
        "Zeile 2, Spalte ort (E): Die Zelle ist leer, der bisherige Wert "
            + "\"Hof\" von Muster, Anna wird gelöscht.",
        "Zeile 2, Spalte geschlecht (F): Die Zelle ist leer, der bisherige "
            + "Wert \"w\" von Muster, Anna wird durch \"o\" ersetzt.",
        "Zeile 2, Spalte zusatzfeld_lizenz (H): Die Zelle ist leer, der "
            + "bisherige Wert \"4711\" von Muster, Anna wird gelöscht."),
        hinweise);
    assertEquals("Hof", anna().getOrt());
  }

  @Test
  void doppelteZeileInDerDateiWarnt() throws Exception
  {
    einHinweis("""
        name;vorname;beitragsgruppe;geburtsdatum
        Muster;Anna;Aktiv;01.02.1985
        Muster;Anna;Aktiv;01.03.1999
        muster;Anna;Aktiv;1.2.1985""", "Zeile 4, Wert \"muster, Anna\": ");
    assertTrue(hinweise.get(0).contains("in Zeile 2"));
  }

  @Test
  void aendernVorhandenerMitgliederWarntNicht() throws Exception
  {
    importiere("""
        name;vorname;beitragsgruppe
        Muster;Anna;Aktiv""");
    try (var frage = mockConstruction(
        de.willuhn.jameica.gui.dialogs.YesNoDialog.class,
        (d, c) -> when(d.open()).thenReturn(true)))
    {
      importiere("id;ort\n" + mitglieder().get(0).getID() + ";Hof");
    }

    assertEquals(List.of(), hinweise);
    assertEquals("Hof", mitglieder().get(0).getOrt());
  }

  // ---- Encoding ----

  private static final String UMLAUTE = """
      name;vorname;beitragsgruppe;ort
      Müßig;Sören;Aktiv;Übungshausen""";

  @ParameterizedTest
  @CsvSource({ "windows-1252,Big5", "windows-1252,UTF-8", "UTF-8,windows-1252",
      "UTF-16,windows-1252" })
  void falschesEncodingWirdNichtStillUebernommen(String gespeichertAls,
      String gewaehlt) throws Exception
  {
    weiter = false;

    assertThrows(ApplicationException.class,
        () -> importiere(UMLAUTE, gespeichertAls, gewaehlt));

    assertEquals(0, mitglieder().size());
  }

  @Test
  void falschesEncodingZeigtEinBeispiel() throws Exception
  {
    weiter = false;

    assertThrows(ApplicationException.class,
        () -> importiere(UMLAUTE, "windows-1252", "Big5"));

    assertEquals(1, hinweise.size(), hinweise.toString());
    assertTrue(hinweise.get(0).startsWith("Das Encoding Big5 passt vermutlich "
        + "nicht. Aus \"Müßig\" wird damit \"M"), hinweise.get(0));
    assertTrue(hinweise.get(0).contains("oder windows-1252 wählen"));
  }

  @ParameterizedTest
  @CsvSource({ "windows-1252,windows-1252", "windows-1252,ISO-8859-1",
      "UTF-8,UTF-8", "UTF-16,UTF-16" })
  void passendesEncodingGibtKeinenHinweis(String gespeichertAls,
      String gewaehlt) throws Exception
  {
    importiere(UMLAUTE, gespeichertAls, gewaehlt);

    assertEquals(List.of(), hinweise);
    assertEquals("Müßig", mitglieder().get(0).getName());
    assertEquals("Übungshausen", mitglieder().get(0).getOrt());
  }

  @Test
  void utf8MitMarkierungAusExcel() throws Exception
  {
    importiere("\uFEFF" + UMLAUTE, "UTF-8", "UTF-8");

    assertEquals("Müßig", mitglieder().get(0).getName());
  }
}
