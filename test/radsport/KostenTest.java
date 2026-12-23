package radsport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.sql.Date;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import de.jost_net.JVerein.Einstellungen;
import de.jost_net.JVerein.rmi.Zusatzbetrag;
import de.jost_net.JVerein.server.AbstractH2Test;
import de.willuhn.datasource.rmi.DBIterator;
import radsport.Kosten.Plan;
import radsport.Kosten.Posten;
import radsport.Lizenz.Feld;

/** Zusatzbeträge aus Lizenzen, Aufbau wie {@link LizenzTest}. */
class KostenTest extends AbstractH2Test
{
  private static final Date FAELLIG = Date.valueOf("2027-01-01");

  private static final List<Posten> KOSTEN = List.of(
      new Posten(Lizenz.RENNSPORT, "Elite", new BigDecimal("80.00")),
      new Posten(Lizenz.RENNSPORT, "Masters", new BigDecimal("60.50")),
      new Posten(Lizenz.RENNSPORT, "Jugend U17", null),
      new Posten(Lizenz.BREITENSPORT, "", BigDecimal.ZERO));

  @BeforeEach
  void mitglieder() throws Exception
  {
    sql("INSERT INTO beitragsgruppe(bezeichnung, betrag, beitragsart) "
        + "VALUES('Erwachsene', 50, 0)");
    for (int id = 1; id <= 5; id++)
    {
      sql("INSERT INTO mitglied(id, adresstyp, personenart, name, vorname, "
          + "strasse, plz, ort, beitragsgruppe, eintritt, zahlungsweg) "
          + "VALUES(" + id + ", 1, 'n', 'Name" + id
          + "', 'Vor', '', '00000', 'Altstadt', 1, '2020-01-01', 1)");
    }
    Lizenz.richteEin(1);
    lizenz(1, Lizenz.RENNSPORT, "Elite");
    lizenz(2, Lizenz.RENNSPORT, "Masters");
    lizenz(3, Lizenz.RENNSPORT, "Jugend U17");
    lizenz(4, Lizenz.BREITENSPORT, "");
  }

  @Test
  void nurKostenpflichtigeLizenzen() throws Exception
  {
    Plan plan = Kosten.plane(2027, KOSTEN);

    assertEquals(List.of("Lizenz 2027 Rennsport Elite",
        "Lizenz 2027 Rennsport Masters"),
        plan.neu().stream().map(Kosten.Vorschlag::getText).toList());
    assertTrue(plan.hinweise().isEmpty());
    assertTrue(Kosten.plane(2026, KOSTEN).neu().isEmpty());
  }

  @Test
  void zweiterDurchlaufLegtNichtsDoppeltAn() throws Exception
  {
    Kosten.lege(Kosten.plane(2027, KOSTEN).neu(), FAELLIG, null);

    Plan plan = Kosten.plane(2027, KOSTEN);
    assertTrue(plan.neu().isEmpty());
    assertEquals(2, plan.vorhanden());
    assertTrue(plan.hinweise().isEmpty());

    Zusatzbetrag z = zusatzbetraege().get(1);
    assertEquals(0, new BigDecimal("60.50").compareTo(z.getBetrag()));
    assertEquals(FAELLIG, z.getFaelligkeit());
    assertTrue(z.isAktiv(FAELLIG));
    // Ein abgerechneter Betrag zählt auch
    sql("UPDATE zusatzbetrag SET ausfuehrung = '2027-01-01'");
    assertTrue(Kosten.plane(2027, KOSTEN).neu().isEmpty());
  }

  @Test
  void neuesJahrKostetNeu() throws Exception
  {
    Kosten.lege(Kosten.plane(2027, KOSTEN).neu(), FAELLIG, null);
    for (Lizenz l : Lizenz.alle())
    {
      if (l.hatLizenz())
      {
        l.beginneJahr(2028);
      }
    }
    assertEquals(2, Kosten.plane(2028, KOSTEN).neu().size());
    // Das Vorjahr bleibt abgerechnet
    assertEquals(2, Kosten.plane(2027, KOSTEN).vorhanden());
    assertTrue(Kosten.plane(2027, KOSTEN).neu().isEmpty());
  }

  @Test
  void geaenderteKlasseWirdNurGemeldet() throws Exception
  {
    Kosten.lege(Kosten.plane(2027, KOSTEN).neu(), FAELLIG, null);
    lizenz(1, Lizenz.RENNSPORT, "Masters");
    lizenz(2, "", "");

    Plan plan = Kosten.plane(2027, KOSTEN);

    assertTrue(plan.neu().isEmpty());
    assertEquals(2, plan.hinweise().size(), plan.hinweise().toString());
    assertTrue(plan.hinweise().get(0).startsWith("Name1, Vor: Es gibt schon"));
    assertTrue(plan.hinweise().get(1).contains("keine passende Lizenz"));
  }

  @Test
  void fehlendeKlasseWirdGemeldet() throws Exception
  {
    lizenz(5, Lizenz.RENNSPORT, "");

    Plan plan = Kosten.plane(2027, KOSTEN);

    assertEquals(2, plan.neu().size());
    assertEquals(1, plan.hinweise().size());
    assertTrue(plan.hinweise().get(0).contains("fehlt die Klasse"));
  }

  @Test
  void ausgetreteneZahlenNicht() throws Exception
  {
    sql("UPDATE mitglied SET austritt = '2020-12-31' WHERE id = 1");
    assertEquals(1, Kosten.plane(2027, KOSTEN).neu().size());
  }

  @Test
  void beiEinemFehlerEntstehtKeinZusatzbetrag() throws Exception
  {
    List<Kosten.Vorschlag> liste = new ArrayList<>(
        Kosten.plane(2027, KOSTEN).neu());
    liste.add(null);
    assertThrows(NullPointerException.class,
        () -> Kosten.lege(liste, FAELLIG, null));
    assertTrue(zusatzbetraege().isEmpty());
  }

  // -------------------------------------------------------------- Hilfsmittel

  private static void lizenz(int mitglied, String art, String klasse)
      throws Exception
  {
    for (Lizenz l : Lizenz.alle())
    {
      if (l.getMitglied().getID().equals(String.valueOf(mitglied)))
      {
        l.speichere(Map.of(Feld.ART, art, Feld.KLASSE, klasse, Feld.JAHR,
            2027, Feld.STATUS, "beantragt"));
      }
    }
  }

  private static List<Zusatzbetrag> zusatzbetraege() throws Exception
  {
    List<Zusatzbetrag> erg = new ArrayList<>();
    DBIterator<Zusatzbetrag> it = Einstellungen.getDBService()
        .createList(Zusatzbetrag.class);
    it.setOrder("ORDER BY id");
    while (it.hasNext())
    {
      erg.add(it.next());
    }
    return erg;
  }

  private static void sql(String befehl) throws Exception
  {
    Einstellungen.getDBService().executeUpdate(befehl, null);
  }
}
