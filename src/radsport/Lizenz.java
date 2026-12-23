package radsport;

import java.rmi.RemoteException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import de.jost_net.JVerein.Einstellungen;
import de.jost_net.JVerein.keys.Datentyp;
import de.jost_net.JVerein.rmi.Felddefinition;
import de.jost_net.JVerein.rmi.Mitglied;
import de.jost_net.JVerein.rmi.Zusatzfelder;
import de.willuhn.datasource.rmi.DBIterator;
import de.willuhn.util.ApplicationException;

/**
 * Lizenz eines Mitglieds. Die Angaben stehen in normalen Zusatzfeldern von
 * OpenJVerein. Sie bleiben also auch ohne dieses Plugin erhalten und lassen
 * sich dort bearbeiten, auswerten und exportieren.
 */
public final class Lizenz
{
  static final String RENNSPORT = "Rennsport";

  static final List<String> ARTEN = List.of(RENNSPORT, "Breitensport");

  static final String ERWARTET = "erwartet";

  static final String RUECKFRAGE = "Rückfrage offen";

  /** In der Reihenfolge des Ablaufs. */
  static final List<String> STATUS = List.of(ERWARTET, "beantragt", RUECKFRAGE,
      "freigegeben", "erhalten");

  enum Feld
  {
    ART("Lizenzart", Datentyp.ZEICHENFOLGE, 50),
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

    private String schluessel()
    {
      return "lizenz_" + name().toLowerCase(Locale.ROOT);
    }
  }

  private final Mitglied mitglied;

  private final Map<Feld, Object> werte = new HashMap<>();

  Lizenz(Mitglied mitglied)
  {
    this.mitglied = mitglied;
  }

  // ------------------------------------------------------------ Zusatzfelder

  /** Vorhandene Felddefinitionen des Plugins. */
  private static Map<Feld, Felddefinition> definitionen()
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
        if (f.schluessel().equals(d.getName()))
        {
          erg.put(f, d);
        }
      }
    }
    return erg;
  }

  static boolean istEingerichtet() throws RemoteException
  {
    return definitionen().size() == Feld.values().length;
  }

  /** Legt fehlende Zusatzfelder an. */
  static void richteEin() throws RemoteException, ApplicationException
  {
    Map<Feld, Felddefinition> da = definitionen();
    for (Feld f : Feld.values())
    {
      if (!da.containsKey(f))
      {
        Felddefinition d = Einstellungen.getDBService()
            .createObject(Felddefinition.class, null);
        d.setName(f.schluessel());
        d.setLabel(f.label);
        d.setDatentyp(f.typ);
        d.setLaenge(f.laenge);
        d.store();
      }
    }
  }

  // ----------------------------------------------------------- Laden, Suchen

  /** Alle heutigen Mitglieder, mit und ohne Lizenz. */
  static List<Lizenz> alle() throws RemoteException
  {
    Map<String, Lizenz> erg = new java.util.LinkedHashMap<>();
    DBIterator<Mitglied> it = Einstellungen.getDBService()
        .createList(Mitglied.class);
    it.addFilter("adresstyp = 1");
    it.addFilter("(austritt IS NULL OR austritt >= ?)",
        java.sql.Date.valueOf(LocalDate.now()));
    it.setOrder("ORDER BY name, vorname");
    while (it.hasNext())
    {
      Mitglied m = it.next();
      erg.put(m.getID(), new Lizenz(m));
    }
    for (Map.Entry<Feld, Felddefinition> d : definitionen().entrySet())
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
    return new ArrayList<>(erg.values());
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
    Map<Feld, Felddefinition> definitionen = definitionen();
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

  public String getArt()
  {
    return text(Feld.ART);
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

  /** Beim Verband sind nur Rennsportlizenzen zusätzlich zu bestellen. */
  public String getPortal()
  {
    return istRennsport() ? jaNein(Feld.PORTAL) : "";
  }

  public String getPapier()
  {
    return istRennsport() ? jaNein(Feld.PAPIER) : "";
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

  boolean istRennsport()
  {
    return RENNSPORT.equals(getArt());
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
    OHNE("Mitglieder ohne Lizenz");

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
    long rennsport = l.stream().filter(Lizenz::istRennsport).count();
    long bestellt = l.stream().filter(x -> x.getPortal().equals("Ja")).count();
    long fragen = l.stream().filter(Filter.RUECKFRAGE::passt).count();
    long spaet = l.stream().filter(Lizenz::istUeberfaellig).count();
    return l.size() + " Lizenzen: " + rennsport + " Rennsport, "
        + (l.size() - rennsport) + " Breitensport. Im Verbandsportal bestellt: "
        + bestellt + " von " + rennsport + " Rennsportlizenzen. Offene "
        + "Rückfragen: " + fragen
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
