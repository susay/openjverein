package radsport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Date;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import de.jost_net.JVerein.Einstellungen;
import de.jost_net.JVerein.server.AbstractH2Test;
import radsport.Lizenz.Feld;
import radsport.Lizenz.Filter;

/**
 * Lizenzen mit erfundenen Mitgliedern in einer Datenbank im Speicher. Braucht
 * die Testklassen von OpenJVerein im Klassenpfad und läuft in dessen
 * Hauptverzeichnis, weil AbstractH2Test dort die plugin.xml liest.
 */
class LizenzTest extends AbstractH2Test
{
  private static final int ANNA = 1;

  private static final int BEN = 2;

  private static final int CLARA = 3;

  @BeforeEach
  void mitglieder() throws Exception
  {
    sql("INSERT INTO beitragsgruppe(bezeichnung, betrag, beitragsart) "
        + "VALUES('Erwachsene', 50, 0)");
    mitglied(ANNA, "Adler", "Anna");
    mitglied(BEN, "Berger", "Ben");
    mitglied(CLARA, "Clausen", "Clara");
  }

  // ------------------------------------------------------------------- Felder

  @Test
  void ohneFelderIstNichtsVorhanden() throws Exception
  {
    assertTrue(Lizenz.vorhandene(1).isEmpty());
    assertEquals(3, Lizenz.alle().size());
  }

  @Test
  void ergaenztNurFehlendeFelder() throws Exception
  {
    // Stand einer Installation mit Version 0.2.0
    Lizenz.richteEin(1);
    sql("DELETE FROM felddefinition WHERE name IN "
        + "('landesverband_nummer', 'lizenz_klasse')");
    speichere(finde(ANNA), Map.of(Feld.ART, Lizenz.RENNSPORT));

    Lizenz.richteEin(1);
    Lizenz.richteEin(1);

    assertEquals(EnumSet.allOf(Feld.class), Lizenz.vorhandene(1));
    assertEquals(Feld.values().length, zahl("felddefinition"));
    assertEquals(Lizenz.RENNSPORT, finde(ANNA).getArt());
  }

  @Test
  void zweiterPlatzTeiltDieVerbandsnummer() throws Exception
  {
    Lizenz.richteEin(1);
    assertEquals(1, Lizenz.plaetze());

    Lizenz.richteEin(2);

    assertEquals(2, Lizenz.plaetze());
    assertEquals(2 * Feld.values().length - 1, zahl("felddefinition"));
  }

  // -------------------------------------------------------- Verbandsnummer

  @Test
  void verbandsnummerGehtOhneLizenz() throws Exception
  {
    Lizenz.richteEin(1);
    speichere(finde(ANNA), Map.of(Feld.VERBANDSNUMMER, "NRW-1"));

    Lizenz anna = finde(ANNA);
    assertEquals("NRW-1", anna.getVerbandsnummer());
    assertFalse(anna.hatLizenz());
    assertEquals(Set.of("Berger, Ben", "Clausen, Clara"),
        namen(Filter.OHNE_NUMMER));
    assertEquals(3, namen(Filter.OHNE).size());
  }

  @Test
  void verbandsnummerGiltFuerAlleLizenzenDesMitglieds() throws Exception
  {
    mitZweiLizenzen();
    speichere(lizenzen(CLARA).get(1), Map.of(Feld.VERBANDSNUMMER, "NRW-3"));

    for (Lizenz l : lizenzen(CLARA))
    {
      assertEquals("NRW-3", l.getVerbandsnummer());
    }
  }

  // ----------------------------------------------------- Arten und Klassen

  @Test
  void nurBreitensportWirdNichtImVerbandsportalBestellt() throws Exception
  {
    Lizenz.richteEin(1);
    speichere(finde(ANNA), Map.of(Feld.ART, Lizenz.RENNSPORT));
    speichere(finde(BEN), Map.of(Feld.ART, Lizenz.BREITENSPORT));
    speichere(finde(CLARA), Map.of(Feld.ART, Lizenz.FUNKTION));

    assertEquals("Nein", finde(ANNA).getPortal());
    assertEquals("", finde(BEN).getPortal());
    assertEquals("Nein", finde(CLARA).getPortal());
    assertEquals(Set.of("Adler, Anna", "Clausen, Clara"),
        namen(Filter.BESTELLEN));

    speichere(finde(CLARA), Map.of(Feld.PORTAL, true));
    assertEquals(Set.of("Adler, Anna"), namen(Filter.BESTELLEN));
    assertEquals("3 Lizenzen: 1 Breitensport, 1 Funktion, 1 Rennsport. Im "
        + "Verbandsportal bestellt: 1 von 2. Offene Rückfragen: 0.",
        Lizenz.zusammenfassung(Lizenz.alle()));
  }

  @Test
  void eigeneKlasseStehtNurBeiIhrerArtZurAuswahl() throws Exception
  {
    Lizenz.richteEin(1);
    speichere(finde(ANNA),
        Map.of(Feld.ART, Lizenz.FUNKTION, Feld.KLASSE, "Streckenposten"));
    speichere(finde(BEN),
        Map.of(Feld.ART, Lizenz.RENNSPORT, Feld.KLASSE, "Masters"));
    List<Lizenz> alle = Lizenz.alle();

    List<String> funktionen = Lizenz.klassen(Lizenz.FUNKTION, alle);
    assertTrue(funktionen.contains("Kommissär"));
    assertTrue(funktionen.contains("Streckenposten"));
    List<String> klassen = Lizenz.klassen(Lizenz.RENNSPORT, alle);
    assertFalse(klassen.contains("Streckenposten"));
    assertEquals(1, klassen.stream().filter("Masters"::equals).count());
    assertTrue(Lizenz.klassen(Lizenz.BREITENSPORT, alle).isEmpty());
  }

  @Test
  void ueberfaelligErstNachDerFrist() throws Exception
  {
    Lizenz.richteEin(1);
    Map<Feld, Object> werte = new HashMap<>(Map.of(Feld.ART,
        Lizenz.RENNSPORT, Feld.STATUS, Lizenz.RUECKFRAGE));
    werte.put(Feld.FRIST, Date.valueOf(LocalDate.now()));
    speichere(finde(ANNA), werte);
    assertFalse(finde(ANNA).istUeberfaellig());

    werte.put(Feld.FRIST, Date.valueOf(LocalDate.now().minusDays(1)));
    speichere(finde(ANNA), werte);
    assertTrue(finde(ANNA).istUeberfaellig());
    assertTrue(Lizenz.zusammenfassung(Lizenz.alle())
        .endsWith("Offene Rückfragen: 1, davon 1 überfällig."));
  }

  // ----------------------------------------------------- Mehrere Lizenzen

  @Test
  void weitereLizenzBrauchtErstFelder() throws Exception
  {
    Lizenz.richteEin(1);
    assertNotNull(finde(ANNA).weitere());
    speichere(finde(ANNA), Map.of(Feld.ART, Lizenz.RENNSPORT));
    assertNull(finde(ANNA).weitere());

    Lizenz.richteEin(2);
    assertNotNull(finde(ANNA).weitere());
  }

  @Test
  void zweiLizenzenStehenInZweiZeilen() throws Exception
  {
    mitZweiLizenzen();

    assertEquals(List.of(Lizenz.RENNSPORT, Lizenz.FUNKTION),
        lizenzen(CLARA).stream().map(Lizenz::getArt).toList());
    assertEquals(List.of("erhalten", Lizenz.ERWARTET),
        lizenzen(CLARA).stream().map(Lizenz::getStatus).toList());
    assertEquals(1, lizenzen(ANNA).size());
    assertEquals(Set.of("Adler, Anna", "Berger, Ben"), namen(Filter.OHNE));
    assertNull(finde(CLARA).weitere());
  }

  @Test
  void freierErsterPlatzWirdWiederVerwendet() throws Exception
  {
    mitZweiLizenzen();
    speichere(finde(CLARA), leer());

    assertEquals(List.of(Lizenz.FUNKTION),
        lizenzen(CLARA).stream().map(Lizenz::getArt).toList());
    assertFalse(namen(Filter.OHNE).contains("Clausen, Clara"));

    speichere(finde(CLARA).weitere(), Map.of(Feld.ART, Lizenz.BREITENSPORT));
    assertEquals(List.of(Lizenz.BREITENSPORT, Lizenz.FUNKTION),
        lizenzen(CLARA).stream().map(Lizenz::getArt).toList());
  }

  // -------------------------------------------------------- Neues Lizenzjahr

  @Test
  void neuesJahrBehaeltArtKlasseUndNummern() throws Exception
  {
    mitZweiLizenzen();
    Map<Feld, Object> werte = new HashMap<>(Map.of(Feld.VERBANDSNUMMER,
        "NRW-3", Feld.KLASSE, "Elite", Feld.NUMMER, "100", Feld.JAHR, 2026,
        Feld.STATUS, Lizenz.RUECKFRAGE, Feld.FRAGE, "Foto fehlt",
        Feld.PORTAL, true, Feld.PAPIER, true));
    werte.put(Feld.FRIST, Date.valueOf("2026-01-15"));
    speichere(finde(CLARA), werte);

    finde(CLARA).beginneJahr(2027);

    Lizenz l = finde(CLARA);
    assertEquals("2027", l.getJahr());
    assertEquals(Lizenz.ERWARTET, l.getStatus());
    assertEquals("", l.getFrage());
    assertNull(l.getFrist());
    assertEquals("Nein", l.getPortal());
    assertEquals("Nein", l.getPapier());
    assertEquals(Lizenz.RENNSPORT, l.getArt());
    assertEquals("Elite", l.getKlasse());
    assertEquals("100", l.getNummer());
    assertEquals("NRW-3", l.getVerbandsnummer());
    // die zweite Lizenz hat ihr eigenes Jahr
    assertEquals("", lizenzen(CLARA).get(1).getJahr());
  }

  // ------------------------------------------------------------- Mitglieder

  @Test
  void ausgetreteneFehlenInDerListe() throws Exception
  {
    Lizenz.richteEin(1);
    speichere(finde(ANNA), Map.of(Feld.ART, Lizenz.RENNSPORT));
    sql("UPDATE mitglied SET austritt = '2020-12-31' WHERE id = " + ANNA);
    sql("UPDATE mitglied SET austritt = '" + LocalDate.now().plusDays(1)
        + "' WHERE id = " + BEN);

    assertEquals(Set.of("Berger, Ben", "Clausen, Clara"),
        namen(Filter.MITGLIEDER));
  }

  // -------------------------------------------------------------- Hilfsmittel

  private static void mitZweiLizenzen() throws Exception
  {
    Lizenz.richteEin(1);
    Lizenz.richteEin(2);
    speichere(finde(CLARA),
        Map.of(Feld.ART, Lizenz.RENNSPORT, Feld.STATUS, "erhalten"));
    speichere(finde(CLARA).weitere(), Map.of(Feld.ART, Lizenz.FUNKTION,
        Feld.KLASSE, "Kommissär", Feld.STATUS, Lizenz.ERWARTET));
  }

  /** So leert der Dialog eine Lizenz bei der Auswahl „keine Lizenz“. */
  private static Map<Feld, Object> leer()
  {
    Map<Feld, Object> werte = new HashMap<>();
    for (Feld f : EnumSet.complementOf(EnumSet.of(Feld.VERBANDSNUMMER)))
    {
      werte.put(f, null);
    }
    return werte;
  }

  private static void speichere(Lizenz l, Map<Feld, Object> werte)
      throws Exception
  {
    l.speichere(werte);
  }

  private static List<Lizenz> lizenzen(int mitglied) throws Exception
  {
    List<Lizenz> erg = new java.util.ArrayList<>();
    for (Lizenz l : Lizenz.alle())
    {
      if (l.getMitglied().getID().equals(String.valueOf(mitglied)))
      {
        erg.add(l);
      }
    }
    return erg;
  }

  private static Lizenz finde(int mitglied) throws Exception
  {
    return lizenzen(mitglied).get(0);
  }

  private static Set<String> namen(Filter filter) throws Exception
  {
    Set<String> erg = new java.util.TreeSet<>();
    for (Lizenz l : Lizenz.alle())
    {
      if (filter.passt(l))
      {
        erg.add(l.getName());
      }
    }
    return erg;
  }

  private static void mitglied(int id, String name, String vorname)
      throws Exception
  {
    sql("INSERT INTO mitglied(id, adresstyp, personenart, name, vorname, "
        + "strasse, plz, ort, beitragsgruppe, eintritt) VALUES(" + id
        + ", 1, 'n', '" + name + "', '" + vorname
        + "', '', '00000', 'Altstadt', 1, '2020-01-01')");
  }

  private static void sql(String befehl) throws Exception
  {
    Einstellungen.getDBService().executeUpdate(befehl, null);
  }

  private static int zahl(String tabelle) throws Exception
  {
    return (Integer) Einstellungen.getDBService()
        .execute("SELECT COUNT(*) FROM " + tabelle, null, rs -> {
          rs.next();
          return rs.getInt(1);
        });
  }
}
