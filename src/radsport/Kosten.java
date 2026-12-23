package radsport;

import java.math.BigDecimal;
import java.rmi.RemoteException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import de.jost_net.JVerein.DBTools.DBTransaction;
import de.jost_net.JVerein.Einstellungen;
import de.jost_net.JVerein.keys.IntervallZusatzzahlung;
import de.jost_net.JVerein.keys.Zahlungsweg;
import de.jost_net.JVerein.rmi.Buchungsart;
import de.jost_net.JVerein.rmi.Zusatzbetrag;
import de.willuhn.datasource.rmi.DBIterator;
import de.willuhn.jameica.system.Settings;
import de.willuhn.util.ApplicationException;

/**
 * Was eine Lizenz das Mitglied kostet. Daraus entstehen Zusatzbeträge von
 * OpenJVerein, die beim nächsten Abrechnungslauf mit eingezogen werden. Das
 * Plugin selbst zieht nichts ein.
 * <p>
 * Die Beträge stehen in den Einstellungen dieses Rechners, weil nur der
 * Kassierer sie braucht.
 */
final class Kosten
{
  private static final String BETRAG = "kosten.";

  private Kosten()
  {
  }

  // ----------------------------------------------------------------- Beträge

  /** Eine Zeile der Kostentabelle. Klasse "" heißt ohne Angabe. */
  public static final class Posten
  {
    private final String art;

    private final String klasse;

    private final BigDecimal betrag;

    Posten(String art, String klasse, BigDecimal betrag)
    {
      this.art = art;
      this.klasse = klasse;
      this.betrag = betrag;
    }

    public String getArt()
    {
      return art;
    }

    public String getKlasse()
    {
      return klasse;
    }

    public BigDecimal getBetrag()
    {
      return betrag;
    }
  }

  static String schluessel(String art, String klasse)
  {
    return BETRAG + art + "." + klasse;
  }

  /** Alle bekannten Lizenztypen, auch die selbst eingetragenen Klassen. */
  static List<Posten> posten(Settings settings, Collection<Lizenz> alle)
  {
    List<Posten> erg = new ArrayList<>();
    for (String art : Lizenz.ARTEN)
    {
      List<String> klassen = Lizenz.klassen(art, alle);
      klassen.add("");
      for (String klasse : klassen)
      {
        String wert = settings.getString(schluessel(art, klasse), null);
        erg.add(new Posten(art, klasse,
            wert == null ? null : new BigDecimal(wert)));
      }
    }
    return erg;
  }

  /** Leer oder 0 heißt, dass diese Lizenz nichts kostet. */
  static void speichere(Settings settings, Posten posten, BigDecimal betrag)
  {
    settings.setAttribute(schluessel(posten.art, posten.klasse),
        betrag == null || betrag.signum() == 0 ? null
            : betrag.toPlainString());
  }

  // -------------------------------------------------------------- Vorschläge

  /** Ein Zusatzbetrag, den es noch nicht gibt. */
  public static final class Vorschlag
  {
    private final Lizenz lizenz;

    private final BigDecimal betrag;

    Vorschlag(Lizenz lizenz, BigDecimal betrag)
    {
      this.lizenz = lizenz;
      this.betrag = betrag;
    }

    public String getName() throws RemoteException
    {
      return lizenz.getName();
    }

    public String getStatus()
    {
      return lizenz.getStatus();
    }

    public String getText()
    {
      return text(lizenz);
    }

    public BigDecimal getBetrag()
    {
      return betrag;
    }
  }

  record Plan(List<Vorschlag> neu, int vorhanden, List<String> hinweise)
  {
  }

  /** Buchungstext, an dem vorhandene Zusatzbeträge erkannt werden. */
  private static String text(Lizenz l)
  {
    return (anfang(l) + " " + l.getKlasse()).trim();
  }

  private static String anfang(Lizenz l)
  {
    return "Lizenz " + l.getJahr() + " " + l.getArt();
  }

  /**
   * Vergleicht die Lizenzen eines Jahres mit den vorhandenen Zusatzbeträgen.
   * Was nicht zusammenpasst, kommt als Hinweis zurück und wird nicht
   * vorgeschlagen, damit niemand doppelt zahlt.
   */
  static Plan plane(int jahr, Collection<Posten> kosten) throws RemoteException
  {
    Map<String, BigDecimal> betraege = new HashMap<>();
    kosten.stream().filter(p -> p.betrag != null && p.betrag.signum() > 0)
        .forEach(p -> betraege.put(schluessel(p.art, p.klasse), p.betrag));
    Map<String, List<Zusatzbetrag>> vorhandene = vorhandene(jahr);
    List<Lizenz> ohne = new ArrayList<>();
    int vorhanden = 0;
    for (Lizenz l : Lizenz.jahr(jahr))
    {
      List<Zusatzbetrag> seine = vorhandene.getOrDefault(
          l.getMitglied().getID(), List.of());
      if (entferne(seine, text(l), true) != null)
      {
        vorhanden++;
      }
      else
      {
        ohne.add(l);
      }
    }
    List<Vorschlag> neu = new ArrayList<>();
    List<String> hinweise = new ArrayList<>();
    for (Lizenz l : ohne)
    {
      Zusatzbetrag anderer = entferne(vorhandene.getOrDefault(
          l.getMitglied().getID(), List.of()), anfang(l), false);
      BigDecimal betrag = betraege.get(schluessel(l.getArt(), l.getKlasse()));
      if (anderer != null)
      {
        hinweise.add(l.getName() + ": Es gibt schon den Zusatzbetrag „"
            + anderer.getBuchungstext() + "“, eingetragen ist jetzt „"
            + text(l) + "“.");
      }
      else if (betrag != null && istMitglied(l))
      {
        neu.add(new Vorschlag(l, betrag));
      }
      else if (betrag == null && l.getKlasse().isEmpty() && istMitglied(l)
          && betraege.keySet().stream()
              .anyMatch(k -> k.startsWith(schluessel(l.getArt(), ""))))
      {
        hinweise.add(l.getName() + ": Bei der Lizenz " + l.getArt()
            + " fehlt die Klasse, deshalb ist der Betrag unklar.");
      }
    }
    for (List<Zusatzbetrag> rest : vorhandene.values())
    {
      for (Zusatzbetrag z : rest)
      {
        hinweise.add(z.getMitglied().getName() + ", "
            + z.getMitglied().getVorname() + ": Zum Zusatzbetrag „"
            + z.getBuchungstext() + "“ gibt es keine passende Lizenz.");
      }
    }
    return new Plan(neu, vorhanden, hinweise);
  }

  private static boolean istMitglied(Lizenz l) throws RemoteException
  {
    Date austritt = l.getMitglied().getAustritt();
    return austritt == null
        || !austritt.before(java.sql.Date.valueOf(LocalDate.now()));
  }

  private static Map<String, List<Zusatzbetrag>> vorhandene(int jahr)
      throws RemoteException
  {
    Map<String, List<Zusatzbetrag>> erg = new HashMap<>();
    DBIterator<Zusatzbetrag> it = Einstellungen.getDBService()
        .createList(Zusatzbetrag.class);
    it.addFilter("buchungstext LIKE ?", "Lizenz " + jahr + " %");
    while (it.hasNext())
    {
      Zusatzbetrag z = it.next();
      erg.computeIfAbsent(z.getMitglied().getID(), x -> new ArrayList<>())
          .add(z);
    }
    return erg;
  }

  private static Zusatzbetrag entferne(List<Zusatzbetrag> liste, String text,
      boolean genau) throws RemoteException
  {
    for (Zusatzbetrag z : liste)
    {
      String t = z.getBuchungstext().trim();
      if (genau ? t.equals(text) : (t + " ").startsWith(text + " "))
      {
        liste.remove(z);
        return z;
      }
    }
    return null;
  }

  // ----------------------------------------------------------------- Anlegen

  /** Legt alle Zusatzbeträge an oder bei einem Fehler keinen. */
  static void lege(Collection<Vorschlag> vorschlaege, Date faelligkeit,
      Buchungsart buchungsart) throws RemoteException, ApplicationException
  {
    DBTransaction.starten();
    try
    {
      for (Vorschlag v : vorschlaege)
      {
        Zusatzbetrag z = Einstellungen.getDBService()
            .createObject(Zusatzbetrag.class, null);
        z.setMitglied(Integer.valueOf(v.lizenz.getMitglied().getID()));
        z.setBuchungstext(v.getText());
        z.setBetrag(v.betrag);
        z.setStartdatum(faelligkeit);
        z.setFaelligkeit(faelligkeit);
        z.setIntervall(IntervallZusatzzahlung.KEIN);
        z.setZahlungsweg(new Zahlungsweg(Zahlungsweg.STANDARD));
        z.setMitgliedzahltSelbst(false);
        if (buchungsart != null)
        {
          z.setBuchungsart(buchungsart);
          z.setBuchungsklasseId(buchungsart.getBuchungsklasseId());
          z.setSteuer(buchungsart.getSteuer());
        }
        z.store();
      }
      DBTransaction.commit();
    }
    catch (RemoteException | ApplicationException | RuntimeException e)
    {
      DBTransaction.rollback();
      throw e;
    }
  }
}
