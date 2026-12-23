package de.jost_net.JVerein.server;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;

import java.io.File;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.util.Date;
import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.*;
import org.mockito.MockedConstruction;

import de.jost_net.JVerein.Einstellungen;
import de.jost_net.JVerein.Einstellungen.Property;
import de.jost_net.JVerein.gui.dialogs.BeitragsgruppenAnlegenDialog;
import de.jost_net.JVerein.io.AbrechnungSEPA;
import de.jost_net.JVerein.io.MitgliederImport;
import de.jost_net.JVerein.keys.*;
import de.jost_net.JVerein.rmi.*;
import de.jost_net.JVerein.util.SteuerUtil;
import de.willuhn.jameica.system.Application;
import de.willuhn.datasource.rmi.DBObject;
import de.willuhn.util.ApplicationException;
import de.willuhn.util.ProgressMonitor;

class SchreibschutzTest extends AbstractH2Test
{
  private Schreibschutz stufe = Schreibschutz.ALLES_ERLAUBT;
  private Mitglied m;
  private Beitragsgruppe bg;
  private Konto k;

  @SuppressWarnings("unchecked")
  private static <T extends DBObject> T neu(Class<T> c) throws Exception
  {
    return (T) Einstellungen.getDBService().createObject(c, null);
  }

  private Mitglied mitglied(String vorname) throws Exception
  {
    Mitglied x = neu(Mitglied.class);
    x.setMitgliedstyp(Long.valueOf(Mitgliedstyp.MITGLIED));
    x.setPersonenart("N");
    x.setName("Muster");
    x.setVorname(vorname);
    x.setGeschlecht("m");
    x.setStrasse("");
    x.setPlz("");
    x.setOrt("");
    x.setStaat("DE");
    x.setAdressierungszusatz("");
    x.setEintritt(new Date());
    x.setGeburtsdatum(new Date(0));
    x.setBeitragsgruppe(bg);
    x.setZahlungsweg(Zahlungsweg.BASISLASTSCHRIFT);
    x.setIban("DE89370400440532013000");
    x.setBic("COBADEFFXXX");
    x.setMandatDatum(new Date());
    x.setMandatVersion(1);
    return x;
  }

  @BeforeEach
  void setUp() throws Exception
  {
    einstellungen.when(
        () -> Einstellungen.getSettingInt(eq("schreibschutz"), anyInt()))
        .thenAnswer(i -> stufe.ordinal());
    Einstellungen.setEinstellung(Property.SEPAMANDATIDSOURCE, SepaMandatIdSource.DBID);
    bg = neu(Beitragsgruppe.class);
    bg.setBezeichnung("Erwachsene");
    bg.setBeitragsArt(ArtBeitragsart.NORMAL.getKey());
    bg.setBetrag(new BigDecimal("50.00"));
    bg.setHasAltersstaffel(false);
    bg.store();
    k = neu(Konto.class);
    k.setNummer("1");
    k.setBezeichnung("Giro");
    k.setEroeffnung(new Date());
    k.store();
    m = mitglied("Max");
    m.store();
    m = (Mitglied) Einstellungen.getDBService().createObject(Mitglied.class, m.getID());
  }

  private void gf()
  {
    stufe = Schreibschutz.OHNE_BANK;
  }

  private void blockiert(org.junit.jupiter.api.function.Executable e)
  {
    assertTrue(assertThrows(ApplicationException.class, e).getMessage().startsWith("Schreibschutz"));
  }

  private Buchung buchung() throws Exception
  {
    Buchung b = neu(Buchung.class);
    b.setKonto(k);
    b.setDatum(new Date());
    b.setBetrag(BigDecimal.TEN);
    b.setName("x");
    return b;
  }

  @Test
  void gfAendertAdresseAberNichtIban() throws Exception
  {
    gf();
    m.setOrt("Neustadt");
    m.setKontoinhaber(""); // Maske macht aus null einen leeren Text
    m.setMandatID(m.getID() + "-1"); // wird beim Speichern nachgetragen
    m.setLetzteAenderung();
    m.store();
    m.setIban("DE02120300000000202051");
    blockiert(m::store);
    blockiert(m::updateForced);
    blockiert(m::delete);
    Mitglied db = (Mitglied) Einstellungen.getDBService().createObject(Mitglied.class, m.getID());
    assertEquals("Neustadt", db.getOrt());
    assertEquals("DE89370400440532013000", db.getIban());
  }

  @Test
  void gfLegtMitgliedMitAllenDatenAn() throws Exception
  {
    Beitragsgruppe zusatz = neu(Beitragsgruppe.class);
    zusatz.setBezeichnung("Zusatz");
    zusatz.setBeitragsArt(ArtBeitragsart.NORMAL.getKey());
    zusatz.setBetrag(BigDecimal.ONE);
    zusatz.setHasAltersstaffel(false);
    zusatz.setSekundaer(true);
    zusatz.store();
    gf();
    Mitglied n = mitglied("Nora");
    n.store();
    n.setLetzteAenderung();
    n.store();
    SekundaereBeitragsgruppe s = neu(SekundaereBeitragsgruppe.class);
    s.setMitglied(Integer.parseInt(n.getID()));
    s.setBeitragsgruppe(Integer.parseInt(zusatz.getID()));
    s.store();
  }

  @Test
  void gfDarfKeineFinanzen() throws Exception
  {
    Buchung alt = buchung();
    alt.store();
    gf();
    blockiert(() -> buchung().store());
    blockiert(alt::delete);
    blockiert(alt::deleteForced);
    blockiert(SteuerUtil::setSteuerToBuchung);
    blockiert(() -> new AbrechnungSEPA().abrechnen(null, mock(ProgressMonitor.class), null, null));
    bg.setBetrag(BigDecimal.ONE);
    blockiert(bg::store);
  }

  @Test
  void gfPflegtZusatzdatenAberKeineEinstellungen() throws Exception
  {
    Wiedervorlage w = neu(Wiedervorlage.class);
    w.setMitglied(Integer.parseInt(m.getID()));
    w.setDatum(new Date());
    w.setVermerk("Anrufen");
    gf();
    w.store();
    w.delete();
    assertThrows(Exception.class, () -> Einstellungen.setEinstellung(Property.NAME, "x"));
  }

  @Test
  void uebernimmtFruehereEinstellung() throws Exception
  {
    Set<String> gesperrt = new HashSet<>();
    einstellungen.when(
        () -> Einstellungen.getSettingInt(eq("schreibschutz"), anyInt()))
        .thenReturn(-1);
    einstellungen.when(
        () -> Einstellungen.getSettingBoolean(startsWith("schreibschutz."), anyBoolean()))
        .thenAnswer(i -> gesperrt.contains(i.getArgument(0)));
    assertEquals(Schreibschutz.ALLES_ERLAUBT, Schreibschutz.aktuell());
    gesperrt.add("schreibschutz.zahlungen");
    assertEquals(Schreibschutz.OHNE_BANK, Schreibschutz.aktuell());
    gesperrt.add("schreibschutz.mitglieder");
    assertEquals(Schreibschutz.NUR_LESEN, Schreibschutz.aktuell());
  }

  @Test
  void nurLesen() throws Exception
  {
    stufe = Schreibschutz.NUR_LESEN;
    m.store(); // unveraendert ist kein Schreiben
    m.setOrt("x");
    blockiert(m::store);
    blockiert(() -> buchung().store());
    assertThrows(Exception.class, () -> Einstellungen.setEinstellung(Property.NAME, "x"));
  }

  @Test
  void jedeTabelleIstGeschuetzt() throws Exception
  {
    StringBuilder fehlt = new StringBuilder();
    for (Class<?> c : Application.getClassLoader().getClassFinder().findImplementors(DBObject.class))
    {
      if (Modifier.isAbstract(c.getModifiers()) || !c.getName().startsWith("de.jost_net.JVerein.server.")) continue;
      if (c == PseudoDBObject.class) continue; // keine Tabelle, nur Abfrageergebnisse
      if (!AbstractSchreibschutzDBObject.class.isAssignableFrom(c))
      {
        fehlt.append(c.getSimpleName()).append(" ohne Schutz; ");
      }
    }
    assertEquals("VersionImpl ohne Schutz; ", fehlt.toString());
  }

  private void importiere(String csv) throws Exception
  {
    File f = File.createTempFile("schreibschutz", ".csv");
    f.deleteOnExit();
    Files.writeString(f.toPath(), csv);
    new MitgliederImport().doImport(null, null, f, "UTF-8",
        mock(ProgressMonitor.class));
  }

  @Test
  void importLegtOhneRechtKeineBeitragsgruppeAn() throws Exception
  {
    try (MockedConstruction<BeitragsgruppenAnlegenDialog> dialog = mockConstruction(
        BeitragsgruppenAnlegenDialog.class))
    {
      gf();
      String meldung = assertThrows(ApplicationException.class,
          () -> importiere(
              "name;vorname;beitragsgruppe;eintritt;geburtsdatum;zahlungsweg\n"
                  + "Neu;Nora;Jugend;01.01.2020;01.01.2010;2\n")).getMessage();
      assertTrue(meldung.contains("nicht gefunden: Jugend"), meldung);
      assertTrue(meldung.contains("legt der Import keine"), meldung);

      assertEquals(0, dialog.constructed().size());
      assertEquals(1, Einstellungen.getDBService()
          .createList(Beitragsgruppe.class).size());
    }
  }
}
