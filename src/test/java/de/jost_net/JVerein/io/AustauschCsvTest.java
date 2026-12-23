package de.jost_net.JVerein.io;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.*;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import org.junit.jupiter.api.*;
import org.mockito.MockedConstruction;
import org.mockito.Mockito;

import de.jost_net.JVerein.Einstellungen;
import de.jost_net.JVerein.Einstellungen.Property;
import de.jost_net.JVerein.keys.*;
import de.jost_net.JVerein.rmi.*;
import de.jost_net.JVerein.server.AbstractH2Test;
import de.willuhn.datasource.rmi.DBIterator;
import de.willuhn.jameica.gui.dialogs.YesNoDialog;
import de.willuhn.util.ProgressMonitor;

/** Austausch GF -> Kassierer mit erfundenen Daten */
class AustauschCsvTest extends AbstractH2Test
{
  private MockedConstruction<YesNoDialog> dialoge;

  private org.mockito.MockedConstruction<de.willuhn.jameica.gui.parts.TreePart> baum;
  private ProgressMonitor monitor;
  private Mitglied max;
  private Buchung buchung;
  private Felddefinition lizenz;

  @SuppressWarnings("unchecked")
  private static <T extends de.willuhn.datasource.rmi.DBObject> T neu(Class<T> c) throws Exception
  {
    return (T) Einstellungen.getDBService().createObject(c, null);
  }

  @BeforeEach
  void setUp() throws Exception
  {
    monitor = mock(ProgressMonitor.class);
    baum = Mockito.mockConstruction(de.willuhn.jameica.gui.parts.TreePart.class,
        (t, c) -> Mockito.doReturn(new ArrayList<>(List.of(c.arguments().get(0)))).when(t).getItems());
    dialoge = Mockito.mockConstruction(YesNoDialog.class, (d, c) -> when(d.open()).thenReturn(true));
    Einstellungen.setEinstellung(Property.EXTERNEMITGLIEDSNUMMER, false);
    Einstellungen.setEinstellung(Property.BEITRAGSMODEL, Beitragsmodel.GLEICHERTERMINFUERALLE.getKey());
    Einstellungen.setEinstellung(Property.SEPAMANDATIDSOURCE, SepaMandatIdSource.DBID);
    Beitragsgruppe bg = neu(Beitragsgruppe.class);
    bg.setBezeichnung("Erwachsene");
    bg.setBeitragsArt(ArtBeitragsart.NORMAL.getKey());
    bg.setBetrag(50.0);
    bg.setHasAltersstaffel(false);
    bg.store();
    lizenz = neu(Felddefinition.class);
    lizenz.setName("lizenzstatus");
    lizenz.setLabel("Lizenzstatus");
    lizenz.setDatentyp(Datentyp.ZEICHENFOLGE);
    lizenz.setLaenge(50);
    lizenz.store();
    max = neu(Mitglied.class);
    max.setMitgliedstyp(Long.valueOf(Mitgliedstyp.MITGLIED));
    max.setPersonenart("N");
    max.setName("Muster");
    max.setVorname("Max");
    max.setGeschlecht("m");
    max.setStrasse("Altweg 1");
    max.setPlz("00000");
    max.setOrt("Altstadt");
    max.setStaat("DE");
    max.setAdressierungszusatz("");
    max.setEintritt(new Date());
    max.setGeburtsdatum(new Date(0));
    max.setBeitragsgruppe(bg);
    max.setZahlungsweg(Zahlungsweg.BASISLASTSCHRIFT);
    max.setIban("DE89370400440532013000");
    max.setBic("COBADEFFXXX");
    max.setMandatDatum(new Date());
    max.setMandatVersion(1);
    max.store();
    Konto k = neu(Konto.class);
    k.setNummer("1");
    k.setBezeichnung("Giro");
    k.setEroeffnung(new Date());
    k.store();
    buchung = neu(Buchung.class);
    buchung.setKonto(k);
    buchung.setDatum(new Date());
    buchung.setBetrag(50.0);
    buchung.setName("Muster, Max");
    buchung.store();
  }

  @AfterEach
  void tearDown()
  {
    dialoge.close();
    baum.close();
  }

  private void csv(String text) throws Exception
  {
    File f = File.createTempFile("austausch", ".csv");
    f.deleteOnExit();
    Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
    new MitgliederImport().doImport(null, null, f, "UTF-8", monitor);
  }

  private Mitglied lade(String id) throws Exception
  {
    return (Mitglied) Einstellungen.getDBService().createObject(Mitglied.class, id);
  }

  private String status(String id) throws Exception
  {
    DBIterator<Zusatzfelder> it = Einstellungen.getDBService().createList(Zusatzfelder.class);
    it.addFilter("mitglied = ?", id);
    return it.hasNext() ? it.next().getFeld() : null;
  }

  @Test
  void aenderungLaesstBankdatenUndBuchungenStehen() throws Exception
  {
    csv("id;strasse;plz;ort;austritt;zusatzfeld_lizenzstatus\n" + max.getID() + ";Neuweg 2;11111;Neustadt;31.12.2099;beantragt\n");
    verify(monitor, never()).log(anyString());
    Mitglied m = lade(max.getID());
    assertEquals("Neuweg 2", m.getStrasse());
    assertNotNull(m.getAustritt());
    assertEquals("beantragt", status(max.getID()));
    assertEquals("DE89370400440532013000", m.getIban());
    assertEquals("Erwachsene", m.getBeitragsgruppe().getBezeichnung());
    assertEquals(1, Einstellungen.getDBService().createList(Mitglied.class).size());
    DBIterator<Buchung> b = Einstellungen.getDBService().createList(Buchung.class);
    assertEquals(1, b.size());
    assertEquals(50.0, b.next().getBetrag());
  }

  @Test
  void neuesMitgliedMitBankdaten() throws Exception
  {
    csv("name;vorname;beitragsgruppe;eintritt;geburtsdatum;zahlungsweg;mandatdatum;mandatversion;iban;zusatzfeld_lizenzstatus\n"
        + "Neu;Nora;Erwachsene;01.01.2027;01.01.2000;1;01.01.2025;1;DE89370400440532013000;erwartet\n");
    verify(monitor, never()).log(anyString());
    DBIterator<Mitglied> it = Einstellungen.getDBService().createList(Mitglied.class);
    it.addFilter("vorname = ?", "Nora");
    Mitglied n = it.next();
    assertEquals("DE89370400440532013000", n.getIban());
    assertEquals("erwartet", status(n.getID()));
  }

  @Test
  void leererAustrittWirdNichtGeloescht() throws Exception
  {
    csv("id;austritt\n" + max.getID() + ";31.12.2099\n");
    csv("id;austritt\n" + max.getID() + ";\n");
    assertNotNull(lade(max.getID()).getAustritt());
  }

  @Test
  void unbekannteIdBrichtAllesAb() throws Exception
  {
    csv("id;ort\n" + max.getID() + ";Neustadt\n999;Irgendwo\n");
    verify(monitor).log(contains("nicht vorhanden"));
    assertEquals("Altstadt", lade(max.getID()).getOrt());
  }

  @Test
  void normalerExportIstKeineImportdatei() throws Exception
  {
    File f = File.createTempFile("export", ".csv");
    f.deleteOnExit();
    new AuswertungMitgliedCSV().go(new ArrayList<>(List.of(max)), f);
    String kopf = Files.readAllLines(f.toPath(), StandardCharsets.UTF_8).get(0);
    System.err.println("KOPF " + kopf.substring(0, 200));
    new MitgliederImport().doImport(null, null, f, "UTF-8", monitor);
    verify(monitor).log(contains("Import abgebrochen"));
  }
}
