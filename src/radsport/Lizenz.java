package radsport;

import java.rmi.RemoteException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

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
 * <p>
 * Diese Felder enthalten immer nur das neueste Lizenzjahr. Vorjahre stehen
 * zusammen in einem eigenen Zusatzfeld, siehe {@link Feld#VERLAUF}.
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
    VERBANDSNUMMER("Mitgliedsnummer Landesverband", "landesverband_nummer",
        50),
    /**
     * Zusammenfassung aller Lizenzen eines Mitglieds, gedacht als Spalte in
     * der Mitgliederliste. Das Plugin schreibt sie bei jeder Änderung neu.
     */
    AKTUELL("Lizenz aktuell", "lizenz_aktuell", 1000),
    /**
     * Lizenzen der Vorjahre, neueste zuerst, getrennt durch Semikolon:
     * {@code 2026 | Rennsport | Elite | 10012345678 | erhalten | Ja | Ja}. Die
     * letzten beiden Angaben sind Verbandsportal und Papierantrag. Bewusst
     * einzeilig, weil OpenJVerein das Feld einzeilig zum Bearbeiten anzeigt.
     */
    VERLAUF("Lizenzen Vorjahre", "lizenz_verlauf", 1000),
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

    /** Name eines Feldes, das je Mitglied nur einmal vorkommt, sonst null. */
    private final String gemeinsam;

    Feld(String label, int typ, int laenge)
    {
      this.label = label;
      this.typ = typ;
      this.laenge = laenge;
      this.gemeinsam = null;
    }

    Feld(String label, String gemeinsam, int laenge)
    {
      this.label = label;
      this.typ = Datentyp.ZEICHENFOLGE;
      this.laenge = laenge;
      this.gemeinsam = gemeinsam;
    }

    String schluessel(int platz)
    {
      return gemeinsam != null ? gemeinsam : "lizenz" + (platz == 1 ? "" : platz) + "_"
          + name().toLowerCase(Locale.ROOT);
    }

    String label(int platz)
    {
      return platz == 1 || gemeinsam != null ? label : platz + ". Lizenz: " + label;
    }
  }

  private final Mitglied mitglied;

  private final int platz;

  /** Aus dem Verlauf gelesen und deshalb nicht mehr zu ändern. */
  private final boolean vorjahr;

  private final Map<Feld, Object> werte = new HashMap<>();

  private Lizenz(Mitglied mitglied, int platz, boolean vorjahr)
  {
    this.mitglied = mitglied;
    this.platz = platz;
    this.vorjahr = vorjahr;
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
    List<Lizenz> liste = new ArrayList<>();
    for (List<Lizenz> l : jeMitglied(false, null).values())
    {
      List<Lizenz> belegt = l.stream().filter(Lizenz::hatLizenz).toList();
      liste.addAll(belegt.isEmpty() ? l.subList(0, 1) : belegt);
    }
    return liste;
  }

  /**
   * Alle Lizenzen eines Jahres, auch die aus dem Verlauf und die von
   * inzwischen ausgetretenen Mitgliedern.
   */
  static List<Lizenz> jahr(int jahr) throws RemoteException
  {
    return alleJahre().stream()
        .filter(l -> l.getJahr().equals(String.valueOf(jahr))).toList();
  }

  /** Jahre, zu denen es Lizenzen gibt, das neueste zuerst. */
  static List<Integer> jahre() throws RemoteException
  {
    return alleJahre().stream().map(l -> (Integer) l.get(Feld.JAHR))
        .filter(Objects::nonNull).distinct().sorted(Comparator.reverseOrder())
        .toList();
  }

  private static List<Lizenz> alleJahre() throws RemoteException
  {
    List<Lizenz> erg = new ArrayList<>();
    for (List<Lizenz> plaetze : jeMitglied(true, null).values())
    {
      plaetze.stream().filter(Lizenz::hatLizenz).forEach(erg::add);
      erg.addAll(plaetze.get(0).verlauf());
    }
    return erg;
  }

  /** Alle Plätze je Mitglieds-id, auch die leeren. */
  private static Map<String, List<Lizenz>> jeMitglied(boolean ausgetretene,
      String nurId) throws RemoteException
  {
    Map<String, List<Lizenz>> erg = new LinkedHashMap<>();
    int plaetze = plaetze();
    for (int platz = 1; platz <= plaetze; platz++)
    {
      lade(platz, ausgetretene, nurId).forEach((id, l) -> erg
          .computeIfAbsent(id, x -> new ArrayList<>()).add(l));
    }
    return erg;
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
      Lizenz l = lade(p, true, mitglied.getID()).get(mitglied.getID());
      if (l != null && !l.hatLizenz())
      {
        return l;
      }
    }
    return null;
  }

  private static Map<String, Lizenz> lade(int platz, boolean ausgetretene,
      String nurId) throws RemoteException
  {
    Map<String, Lizenz> erg = new LinkedHashMap<>();
    DBIterator<Mitglied> it = Einstellungen.getDBService()
        .createList(Mitglied.class);
    it.addFilter("adresstyp = 1");
    if (!ausgetretene)
    {
      it.addFilter("(austritt IS NULL OR austritt >= ?)",
          java.sql.Date.valueOf(LocalDate.now()));
    }
    if (nurId != null)
    {
      it.addFilter("id = ?", nurId);
    }
    it.setOrder("ORDER BY name, vorname");
    while (it.hasNext())
    {
      Mitglied m = it.next();
      erg.put(m.getID(), new Lizenz(m, platz, false));
    }
    for (Map.Entry<Feld, Felddefinition> d : definitionen(platz).entrySet())
    {
      DBIterator<Zusatzfelder> felder = Einstellungen.getDBService()
          .createList(Zusatzfelder.class);
      felder.addFilter("felddefinition = ?", d.getValue().getID());
      if (nurId != null)
      {
        felder.addFilter("mitglied = ?", nurId);
      }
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

  /**
   * Speichert die übergebenen Werte, soweit sie sich geändert haben. Beginnt
   * damit ein neues Lizenzjahr, kommt der bisherige Stand in den Verlauf.
   */
  void speichere(Map<Feld, Object> neu)
      throws RemoteException, ApplicationException
  {
    if (vorjahr)
    {
      throw new ApplicationException(
          "Lizenzen aus Vorjahren lassen sich nur ansehen.");
    }
    Map<Feld, Object> alles = new HashMap<>(neu);
    if (beginntNeuesJahr(neu))
    {
      alles.put(Feld.VERLAUF, verlaufMitDiesemJahr());
    }
    schreibe(alles);
    List<Lizenz> plaetze = jeMitglied(true, mitglied.getID())
        .get(mitglied.getID());
    plaetze.get(0).schreibeAktuell(plaetze);
  }

  private void schreibe(Map<Feld, Object> neu)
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

  // ------------------------------------------------------ Vorjahre, aktuell

  private boolean beginntNeuesJahr(Map<Feld, Object> neu)
  {
    return hatLizenz() && werte.get(Feld.JAHR) instanceof Integer alt
        && neu.get(Feld.JAHR) instanceof Integer jahr && jahr > alt;
  }

  private String verlaufMitDiesemJahr()
      throws RemoteException, ApplicationException
  {
    if (!vorhandene().contains(Feld.VERLAUF))
    {
      throw new ApplicationException("Für die Vorjahre fehlt noch ein "
          + "Zusatzfeld. Bitte zuerst unter Radsport, Lizenzen auf "
          + "„Lizenzfelder anlegen“ klicken, sonst ginge der Stand von "
          + getJahr() + " verloren.");
    }
    // Neu lesen, der Verlauf gilt für alle Lizenzen des Mitglieds
    String bisher = lade(1, true, mitglied.getID())
        .get(mitglied.getID()).text(Feld.VERLAUF);
    List<String> eintraege = new ArrayList<>();
    eintraege.add(Stream.of(getJahr(), getArt(), getKlasse(), getNummer(),
        getStatus(), getPortal(), getPapier())
        .map(x -> x.replace('|', '/').replace(';', ',').trim())
        .collect(Collectors.joining(" | ")));
    Stream.of(bisher.split(";")).map(String::trim)
        .filter(x -> !x.isEmpty() && !eintraege.contains(x))
        .forEach(eintraege::add);
    // Reicht für etwa 13 Einträge, danach fällt der älteste weg
    while (String.join("; ", eintraege).length() > Feld.VERLAUF.laenge)
    {
      eintraege.remove(eintraege.size() - 1);
    }
    return String.join("; ", eintraege);
  }

  /** Die Lizenzen der Vorjahre dieses Mitglieds. */
  private List<Lizenz> verlauf()
  {
    List<Lizenz> erg = new ArrayList<>();
    for (String eintrag : text(Feld.VERLAUF).split(";"))
    {
      String[] x = eintrag.split("\\|", -1);
      if (x.length < 7 || !x[0].trim().matches("\\d{4}"))
      {
        continue; // leer oder von Hand geändert
      }
      Lizenz l = new Lizenz(mitglied, platz, true);
      l.werte.put(Feld.VERBANDSNUMMER, werte.get(Feld.VERBANDSNUMMER));
      l.werte.put(Feld.JAHR, Integer.valueOf(x[0].trim()));
      l.werte.put(Feld.ART, x[1].trim());
      l.werte.put(Feld.KLASSE, x[2].trim());
      l.werte.put(Feld.NUMMER, x[3].trim());
      l.werte.put(Feld.STATUS, x[4].trim());
      l.werte.put(Feld.PORTAL, x[5].trim().equals("Ja"));
      l.werte.put(Feld.PAPIER, x[6].trim().equals("Ja"));
      erg.add(l);
    }
    return erg;
  }

  /** Zum Beispiel „Rennsport Elite 2027 (erwartet)“. */
  private String kurz()
  {
    return Stream.of(getArt(), getKlasse(), getJahr(),
        getStatus().isEmpty() ? "" : "(" + getStatus() + ")")
        .filter(x -> !x.isEmpty()).collect(Collectors.joining(" "));
  }

  private void schreibeAktuell(List<Lizenz> plaetze)
      throws RemoteException, ApplicationException
  {
    String neu = plaetze.stream().filter(Lizenz::hatLizenz).map(Lizenz::kurz)
        .collect(Collectors.joining(", "));
    if (!neu.equals(text(Feld.AKTUELL)) && vorhandene().contains(Feld.AKTUELL))
    {
      schreibe(Map.of(Feld.AKTUELL, neu));
    }
  }

  /**
   * Gleicht „Lizenz aktuell“ bei allen Mitgliedern ab, zum Beispiel nach einem
   * CSV-Import oder wenn jemand die Zusatzfelder direkt geändert hat.
   */
  static void aktualisiereAlle() throws RemoteException, ApplicationException
  {
    for (List<Lizenz> plaetze : jeMitglied(true, null).values())
    {
      plaetze.get(0).schreibeAktuell(plaetze);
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

  /** Sucht im Namen in beiden Reihenfolgen, leere Angaben passen immer. */
  boolean passt(String name, String art, String klasse)
  {
    try
    {
      String n = name.trim().toLowerCase(Locale.GERMAN);
      return (getName() + " " + mitglied.getVorname() + " "
          + mitglied.getName()).toLowerCase(Locale.GERMAN).contains(n)
          && (art.isEmpty() || getArt().equals(art))
          && (klasse.isEmpty() || getKlasse().equals(klasse));
    }
    catch (RemoteException e)
    {
      throw new IllegalStateException(e);
    }
  }

  /** Steht schon auf diesem Jahr oder einem späteren. */
  boolean istAbJahr(int jahr)
  {
    return werte.get(Feld.JAHR) instanceof Integer j && j >= jahr;
  }

  boolean istVorjahr()
  {
    return vorjahr;
  }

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

  /**
   * Setzt eine Lizenz für ein neues Jahr auf Anfang. Der bisherige Stand
   * bleibt im Verlauf, nur die Rückfrage nicht.
   */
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
