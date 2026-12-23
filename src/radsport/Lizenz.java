package radsport;

import java.rmi.RemoteException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import de.jost_net.JVerein.Einstellungen;
import de.jost_net.JVerein.keys.Datentyp;
import de.jost_net.JVerein.rmi.Felddefinition;
import de.jost_net.JVerein.rmi.Mitglied;
import de.jost_net.JVerein.rmi.Zusatzfelder;
import de.willuhn.datasource.rmi.DBIterator;
import de.willuhn.util.ApplicationException;

/**
 * Eine Lizenz eines Mitglieds und seine Nummer beim Landesverband. Die
 * Angaben stehen in normalen Zusatzfeldern von OpenJVerein. Sie bleiben also
 * auch ohne dieses Plugin erhalten und lassen sich dort bearbeiten, auswerten
 * und exportieren.
 * <p>
 * Hat jemand mehrere Lizenzen, bekommt jede einen eigenen Platz mit eigenen
 * Zusatzfeldern. Die Felder ab Platz 2 entstehen erst bei Bedarf.
 */
public final class Lizenz
{
  static final String RENNSPORT = "Rennsport";

  static final String BREITENSPORT = "Breitensport";

  static final String FUNKTION = "Funktion";

  static final List<String> ARTEN = List.of(RENNSPORT, BREITENSPORT,
      FUNKTION);

  /**
   * Vorschläge nach Sportordnung 04/2025 (4.5 und 5.1) und Gebührenordnung
   * 2027 des Radsportverbands NRW. Andere Werte lassen sich frei eintragen
   * und stehen danach auch zur Auswahl.
   */
  private static final Map<String, List<String>> KLASSEN = Map.of(RENNSPORT,
      List.of("Elite", "Masters", "U23", "Junioren U19", "Jugend U17",
          "Schüler U15", "Schüler U13", "Schüler U11"),
      FUNKTION,
      List.of("Kommissär", "Kampfrichter", "Schiedsrichter", "Spielleiter",
          "Sportlicher Leiter", "Betreuer", "Mechaniker", "Physiotherapeut",
          "Mannschaftsarzt", "Fahrer", "Schrittmacher", "Veranstalter",
          "Organisator"));

  static final String ERWARTET = "erwartet";

  static final String RUECKFRAGE = "Rückfrage offen";

  /** In der Reihenfolge des Ablaufs. */
  static final List<String> STATUS = List.of(ERWARTET, "beantragt", RUECKFRAGE,
      "freigegeben", "erhalten");

  enum Feld
  {
    /** Hat jedes gemeldete Mitglied, auch ohne Lizenz. */
    VERBANDSNUMMER("Mitgliedsnummer Landesverband", Datentyp.ZEICHENFOLGE, 50)
    {
      @Override
      String schluessel(int platz)
      {
        return "landesverband_nummer";
      }

      @Override
      String label(int platz)
      {
        return label;
      }
    },
    ART("Lizenzart", Datentyp.ZEICHENFOLGE, 50),
    KLASSE("Lizenzklasse / Funktion", Datentyp.ZEICHENFOLGE, 50),
    NUMMER("Lizenznummer / UCI-ID", Datentyp.ZEICHENFOLGE, 50),
    JAHR("Lizenzjahr", Datentyp.GANZZAHL, 4),
    STATUS("Lizenzstatus", Datentyp.ZEICHENFOLGE, 50),
    FRAGE("Lizenz Rückfrage", Datentyp.ZEICHENFOLGE, 1000),
    FRIST("Lizenz Rückfrage bis", Datentyp.DATUM, 10),
    PORTAL("Lizenz im Verbandsportal bestellt", Datentyp.JANEIN, 5),
    PAPIER("Lizenz Papierantrag verschickt", Datentyp.JANEIN, 5);

    final String label;

    private final int typ;

    private final int laenge;

    Feld(String label, int typ, int laenge)
    {
      this.label = label;
      this.typ = typ;
      this.laenge = laenge;
    }

    String schluessel(int platz)
    {
      return "lizenz" + (platz == 1 ? "" : platz) + "_"
          + name().toLowerCase(Locale.ROOT);
    }

    String label(int platz)
    {
      return platz == 1 ? label : platz + ". Lizenz: " + label;
    }
  }

  private final Mitglied mitglied;

  private final int platz;

  private final Map<Feld, Object> werte = new HashMap<>();

  Lizenz(Mitglied mitglied, int platz)
  {
    this.mitglied = mitglied;
    this.platz = platz;
  }

  // ------------------------------------------------------------ Zusatzfelder

  /** Vorhandene Felddefinitionen des Plugins für einen Platz. */
  private static Map<Feld, Felddefinition> definitionen(int platz)
      throws RemoteException
  {
    Map<Feld, Felddefinition> erg = new HashMap<>();
    DBIterator<Felddefinition> it = Einstellungen.getDBService()
        .createList(Felddefinition.class);
    while (it.hasNext())
    {
      Felddefinition d = it.next();
      for (Feld f : Feld.values())
      {
        if (f.schluessel(platz).equals(d.getName()))
        {
          erg.put(f, d);
        }
      }
    }
    return erg;
  }

  /** Felder, die es in dieser Datenbank für einen Platz schon gibt. */
  static Set<Feld> vorhandene(int platz) throws RemoteException
  {
    return definitionen(platz).keySet();
  }

  Set<Feld> vorhandene() throws RemoteException
  {
    return vorhandene(platz);
  }

  /** So viele Lizenzen je Mitglied sind in dieser Datenbank möglich. */
  static int plaetze() throws RemoteException
  {
    int n = 1;
    while (vorhandene(n + 1).contains(Feld.ART))
    {
      n++;
    }
    return n;
  }

  /** Legt fehlende Zusatzfelder an. */
  static void richteEin(int platz) throws RemoteException, ApplicationException
  {
    Map<Feld, Felddefinition> da = definitionen(platz);
    for (Feld f : Feld.values())
    {
      if (!da.containsKey(f))
      {
        Felddefinition d = Einstellungen.getDBService()
            .createObject(Felddefinition.class, null);
        d.setName(f.schluessel(platz));
        d.setLabel(f.label(platz));
        d.setDatentyp(f.typ);
        d.setLaenge(f.laenge);
        d.store();
      }
    }
  }

  // ----------------------------------------------------------- Laden, Suchen

  /**
   * Alle heutigen Mitglieder mit ihren Lizenzen. Wer keine Lizenz hat, steht
   * einmal ohne Lizenz in der Liste.
   */
  static List<Lizenz> alle() throws RemoteException
  {
    Map<String, List<Lizenz>> erg = new LinkedHashMap<>();
    int plaetze = plaetze();
    for (int platz = 1; platz <= plaetze; platz++)
    {
      lade(platz).forEach((id, l) -> erg
          .computeIfAbsent(id, x -> new ArrayList<>()).add(l));
    }
    List<Lizenz> liste = new ArrayList<>();
    for (List<Lizenz> l : erg.values())
    {
      List<Lizenz> belegt = l.stream().filter(Lizenz::hatLizenz).toList();
      liste.addAll(belegt.isEmpty() ? l.subList(0, 1) : belegt);
    }
    return liste;
  }

  /**
   * Der erste freie Platz desselben Mitglieds, oder null, wenn dafür erst
   * Zusatzfelder anzulegen sind.
   */
  Lizenz weitere() throws RemoteException
  {
    int plaetze = plaetze();
    for (int p = 1; p <= plaetze; p++)
    {
      Lizenz l = lade(p).get(mitglied.getID());
      if (l != null && !l.hatLizenz())
      {
        return l;
      }
    }
    return null;
  }

  private static Map<String, Lizenz> lade(int platz) throws RemoteException
  {
    Map<String, Lizenz> erg = new LinkedHashMap<>();
    DBIterator<Mitglied> it = Einstellungen.getDBService()
        .createList(Mitglied.class);
    it.addFilter("adresstyp = 1");
    it.addFilter("(austritt IS NULL OR austritt >= ?)",
        java.sql.Date.valueOf(LocalDate.now()));
    it.setOrder("ORDER BY name, vorname");
    while (it.hasNext())
    {
      Mitglied m = it.next();
      erg.put(m.getID(), new Lizenz(m, platz));
    }
    for (Map.Entry<Feld, Felddefinition> d : definitionen(platz).entrySet())
    {
      DBIterator<Zusatzfelder> felder = Einstellungen.getDBService()
          .createList(Zusatzfelder.class);
      felder.addFilter("felddefinition = ?", d.getValue().getID());
      while (felder.hasNext())
      {
        Zusatzfelder z = felder.next();
        Lizenz l = erg.get(z.getMitglied().getID());
        if (l != null)
        {
          l.werte.put(d.getKey(), lies(d.getKey(), z));
        }
      }
    }
    return erg;
  }

  private static Object lies(Feld f, Zusatzfelder z) throws RemoteException
  {
    return switch (f.typ)
    {
      case Datentyp.DATUM -> z.getFeldDatum();
      case Datentyp.GANZZAHL -> z.getFeldGanzzahl();
      case Datentyp.JANEIN -> z.getFeldJaNein();
      default -> z.getFeld();
    };
  }

  /** Speichert die übergebenen Werte, soweit sie sich geändert haben. */
  void speichere(Map<Feld, Object> neu)
      throws RemoteException, ApplicationException
  {
    Map<Feld, Felddefinition> definitionen = definitionen(platz);
    for (Map.Entry<Feld, Object> e : neu.entrySet())
    {
      Feld f = e.getKey();
      if (gleich(werte.get(f), e.getValue()))
      {
        continue;
      }
      Felddefinition d = definitionen.get(f);
      DBIterator<Zusatzfelder> it = Einstellungen.getDBService()
          .createList(Zusatzfelder.class);
      it.addFilter("mitglied = ?", mitglied.getID());
      it.addFilter("felddefinition = ?", d.getID());
      Zusatzfelder z = it.hasNext() ? it.next()
          : Einstellungen.getDBService().createObject(Zusatzfelder.class,
              null);
      z.setMitglied(Integer.parseInt(mitglied.getID()));
      z.setFelddefinition(Integer.parseInt(d.getID()));
      switch (f.typ)
      {
        case Datentyp.DATUM -> z.setFeldDatum((Date) e.getValue());
        case Datentyp.GANZZAHL -> z.setFeldGanzzahl((Integer) e.getValue());
        case Datentyp.JANEIN -> z.setFeldJaNein((Boolean) e.getValue());
        default -> z.setFeld((String) e.getValue());
      }
      z.store();
      werte.put(f, e.getValue());
    }
  }

  private static boolean gleich(Object a, Object b)
  {
    return leer(a) ? leer(b) : a.equals(b);
  }

  private static boolean leer(Object o)
  {
    return o == null || o.equals("") || o.equals(Boolean.FALSE);
  }

  Object get(Feld f)
  {
    return werte.get(f);
  }

  // ---------------------------------------------------- Werte für die Liste

  public Mitglied getMitglied()
  {
    return mitglied;
  }

  public String getName() throws RemoteException
  {
    return mitglied.getName() + ", " + mitglied.getVorname();
  }

  public Date getGeburtsdatum() throws RemoteException
  {
    return mitglied.getGeburtsdatum();
  }

  public String getVerbandsnummer()
  {
    return text(Feld.VERBANDSNUMMER);
  }

  public String getArt()
  {
    return text(Feld.ART);
  }

  public String getKlasse()
  {
    return text(Feld.KLASSE);
  }

  public String getNummer()
  {
    return text(Feld.NUMMER);
  }

  public String getJahr()
  {
    return text(Feld.JAHR);
  }

  public String getStatus()
  {
    return text(Feld.STATUS);
  }

  public String getFrage()
  {
    return text(Feld.FRAGE);
  }

  public Date getFrist()
  {
    return (Date) werte.get(Feld.FRIST);
  }

  public String getPortal()
  {
    return brauchtPortal() ? jaNein(Feld.PORTAL) : "";
  }

  public String getPapier()
  {
    return brauchtPortal() ? jaNein(Feld.PAPIER) : "";
  }

  private String jaNein(Feld f)
  {
    return Boolean.TRUE.equals(werte.get(f)) ? "Ja" : "Nein";
  }

  private String text(Feld f)
  {
    Object o = werte.get(f);
    return o == null ? "" : o.toString();
  }

  // ------------------------------------------------------------ Arbeitslisten

  boolean hatLizenz()
  {
    return !getArt().isEmpty();
  }

  /**
   * Breitensportlizenzen dürfen beim Verband nicht bestellt werden, alle
   * anderen Lizenzen stehen in seiner Gebührenordnung.
   */
  boolean brauchtPortal()
  {
    return hatLizenz() && !BREITENSPORT.equals(getArt());
  }

  /** Vorschläge und alles, was der Verein selbst schon eingetragen hat. */
  static List<String> klassen(String art, Collection<Lizenz> alle)
  {
    Set<String> erg = new LinkedHashSet<>(
        KLASSEN.getOrDefault(art, List.of()));
    alle.stream().filter(l -> l.getArt().equals(art)).map(Lizenz::getKlasse)
        .filter(k -> !k.isEmpty()).sorted().forEach(erg::add);
    return new ArrayList<>(erg);
  }

  boolean istUeberfaellig()
  {
    return getStatus().equals(RUECKFRAGE) && getFrist() != null
        && getFrist().before(Date.from(LocalDate.now()
            .atStartOfDay(ZoneId.systemDefault()).toInstant()));
  }

  /** Auswahl in der Lizenzliste. */
  enum Filter
  {
    ALLE("Alle Lizenzen"), OFFEN("Noch nicht erhalten"),
    ERWARTET("Antrag erwartet"), RUECKFRAGE("Rückfrage offen"),
    BESTELLEN("Im Verbandsportal noch zu bestellen"),
    PAPIER("Papierantrag noch nicht verschickt"),
    OHNE("Mitglieder ohne Lizenz"), MITGLIEDER("Alle Mitglieder"),
    OHNE_NUMMER("Mitglieder ohne Nummer beim Landesverband");

    private final String text;

    Filter(String text)
    {
      this.text = text;
    }

    boolean passt(Lizenz l)
    {
      return switch (this)
      {
        case ALLE -> l.hatLizenz();
        case OFFEN -> l.hatLizenz() && !l.getStatus().equals("erhalten");
        case ERWARTET -> l.hatLizenz()
            && (l.getStatus().isEmpty() || l.getStatus().equals(Lizenz.ERWARTET));
        case RUECKFRAGE -> l.hatLizenz()
            && l.getStatus().equals(Lizenz.RUECKFRAGE);
        case BESTELLEN -> l.getPortal().equals("Nein");
        case PAPIER -> l.getPapier().equals("Nein");
        case OHNE -> !l.hatLizenz();
        case MITGLIEDER -> true;
        case OHNE_NUMMER -> l.getVerbandsnummer().isEmpty();
      };
    }

    @Override
    public String toString()
    {
      return text;
    }
  }

  static String zusammenfassung(Collection<Lizenz> alle)
  {
    List<Lizenz> l = alle.stream().filter(Lizenz::hatLizenz).toList();
    List<Lizenz> portal = l.stream().filter(Lizenz::brauchtPortal).toList();
    long bestellt = portal.stream().filter(x -> x.getPortal().equals("Ja"))
        .count();
    long fragen = l.stream().filter(Filter.RUECKFRAGE::passt).count();
    long spaet = l.stream().filter(Lizenz::istUeberfaellig).count();
    Map<String, Long> arten = l.stream().collect(Collectors.groupingBy(
        Lizenz::getArt, TreeMap::new, Collectors.counting()));
    return l.size() + " Lizenzen" + arten.entrySet().stream()
        .map(e -> e.getValue() + " " + e.getKey())
        .collect(Collectors.joining(", ", l.isEmpty() ? "" : ": ", "."))
        + " Im Verbandsportal bestellt: " + bestellt + " von " + portal.size()
        + ". Offene Rückfragen: " + fragen
        + (spaet == 0 ? "." : ", davon " + spaet + " überfällig.");
  }

  /** Ab Oktober wird schon für das nächste Jahr gemeldet. */
  static int naechstesJahr()
  {
    LocalDate heute = LocalDate.now();
    return heute.getYear() + (heute.getMonthValue() >= 10 ? 1 : 0);
  }

  /** Setzt eine Lizenz für ein neues Jahr auf Anfang. */
  void beginneJahr(int jahr) throws RemoteException, ApplicationException
  {
    Map<Feld, Object> neu = new HashMap<>();
    neu.put(Feld.JAHR, jahr);
    neu.put(Feld.STATUS, ERWARTET);
    neu.put(Feld.FRAGE, "");
    neu.put(Feld.FRIST, null);
    neu.put(Feld.PORTAL, false);
    neu.put(Feld.PAPIER, false);
    speichere(neu);
  }
}
