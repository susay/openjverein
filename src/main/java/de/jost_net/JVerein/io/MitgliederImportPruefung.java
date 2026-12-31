package de.jost_net.JVerein.io;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.rmi.RemoteException;
import java.sql.ResultSetMetaData;
import java.sql.Types;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import jakarta.mail.internet.AddressException;

import de.jost_net.JVerein.Einstellungen;
import de.jost_net.JVerein.Einstellungen.Property;
import de.jost_net.JVerein.io.CsvTabelle.Zeile;
import de.jost_net.JVerein.keys.Beitragsmodel;
import de.jost_net.JVerein.keys.Datentyp;
import de.jost_net.JVerein.keys.SepaMandatIdSource;
import de.jost_net.JVerein.keys.Staat;
import de.jost_net.JVerein.keys.Zahlungsrhythmus;
import de.jost_net.JVerein.keys.Zahlungstermin;
import de.jost_net.JVerein.keys.Zahlungsweg;
import de.jost_net.JVerein.rmi.Beitragsgruppe;
import de.jost_net.JVerein.rmi.Eigenschaft;
import de.jost_net.JVerein.rmi.Eigenschaften;
import de.jost_net.JVerein.rmi.Felddefinition;
import de.jost_net.JVerein.rmi.Mitglied;
import de.jost_net.JVerein.rmi.Mitgliedstyp;
import de.jost_net.JVerein.rmi.SekundaereBeitragsgruppe;
import de.jost_net.JVerein.rmi.Zusatzfelder;
import de.jost_net.JVerein.util.EmailValidator;
import de.jost_net.OBanToo.SEPA.BIC;
import de.jost_net.OBanToo.SEPA.IBAN;
import de.jost_net.OBanToo.SEPA.SEPAException;
import de.willuhn.datasource.rmi.DBIterator;
import de.willuhn.datasource.rmi.DBObject;
import de.willuhn.datasource.rmi.ObjectNotFoundException;

/**
 * Prüft eine Importdatei vollständig, bevor der {@link MitgliederImport} etwas
 * speichert, und sammelt alle Fehler und Hinweise. Der Import behält seine
 * eigenen Prüfungen als letzte Absicherung.
 */
class MitgliederImportPruefung
{
  /** Alle festen Spalten, die der Import auswertet */
  static final List<String> SPALTEN = List.of("id", "adresstyp", "personenart",
      "anrede", "titel", "name", "vorname", "adressierungszusatz", "strasse",
      "plz", "ort", "staat", "geburtsdatum", "geschlecht", "eintritt",
      "austritt", "kuendigung", "sterbetag", "beitragsgruppe",
      "individuellerbeitrag", "voll_zahlerid", "abweichende_zahlerid",
      "zahlungsweg", "zahlungsrhythmus", "zahlungstermin", "mandatid",
      "mandatdatum", "mandatversion", "iban", "bic", "kontoinhaber", "email",
      "telefonprivat", "telefondienstlich", "handy", "externemitgliedsnummer",
      "vermerk1", "vermerk2");

  private static final List<String> DATUMSSPALTEN = List.of("geburtsdatum",
      "eintritt", "austritt", "kuendigung", "sterbetag", "mandatdatum");

  /** Hier bricht ein ungültiges Datum den Import nicht ab */
  private static final List<String> NUR_WARNUNG = List.of("kuendigung",
      "sterbetag");

  private static final DateTimeFormatter DATUM = DateTimeFormatter
      .ofPattern("d.M.uuuu").withResolverStyle(ResolverStyle.STRICT);

  private static final DateTimeFormatter ANZEIGE = DateTimeFormatter
      .ofPattern("dd.MM.uuuu");

  /** Spuren falsch gelesener Umlaute, auch wenn sie schon in der Datei sind */
  private static final Pattern KAPUTT = Pattern
      .compile("\uFFFD|\\p{IsHan}|Ã[^\\p{IsAlphabetic}\\s]|Ã[ŸƒÂ]"
          + "|\\p{L}\\?\\p{L}");

  /** So zeigt Excel lange Zahlen an, zum Beispiel 4,91712E+11 */
  private static final Pattern GERUNDET = Pattern
      .compile("\\d([.,]\\d+)?E\\+\\d+");

  private static final int ZEILEN_IN_MELDUNG = 10;

  private final CsvTabelle tabelle;

  private final List<ImportMeldung> meldungen = new ArrayList<>();

  /** Fehlende Spalte -> Zeilen, die sie brauchen */
  private final Map<String, List<Integer>> fehlendeSpalten = new LinkedHashMap<>();

  /** Lokale (negative) Id -> Zeile */
  private final Map<Integer, Integer> lokaleIds = new HashMap<>();

  /** Name, Vorname und Geburtsdatum -> Mitglieder in OpenJVerein */
  private final Map<String, List<Mitglied>> vorhandene = new HashMap<>();

  /** Name, Vorname und Geburtsdatum -> Zeilen in der Datei */
  private final Map<String, List<Integer>> inDatei = new HashMap<>();

  /** ID aus der Datei -> Zeile */
  private final Map<Integer, Integer> ids = new HashMap<>();

  private final List<ImportTreffer> treffer = new ArrayList<>();

  /** Zeilen mit Mitgliedern, die es ohne ID in der Datei schon gibt */
  private final List<Integer> ohneId = new ArrayList<>();

  private ImportMeldung ursache;

  private final Map<String, Integer> externeNummern = new HashMap<>();

  private final List<Felddefinition> zusatzfelder = new ArrayList<>();

  private final List<Eigenschaft> eigenschaften = new ArrayList<>();

  private final List<Beitragsgruppe> sekundaere = new ArrayList<>();

  /** Spalte -> so viele Zeichen passen in die Datenbank */
  private final Map<String, Integer> laengen = new HashMap<>();

  private boolean falschesEncoding = false;

  private Zeile zeile;

  MitgliederImportPruefung(CsvTabelle tabelle)
  {
    this.tabelle = tabelle;
  }

  /**
   * @param text
   *          Inhalt der Datei mit dem gewählten Encoding
   * @param erkannt
   *          Inhalt der Datei mit dem erkannten Encoding
   */
  void pruefeEncoding(String text, String gewaehltesEncoding, String erkannt,
      String erkanntesEncoding)
  {
    if (text.equals(erkannt) || Charset.forName(gewaehltesEncoding)
        .equals(Charset.forName(erkanntesEncoding)))
    {
      return;
    }
    String[] ist = text.split("[;\\r\\n]+");
    String[] soll = erkannt.split("[;\\r\\n]+");
    int i = 0;
    while (i < ist.length - 1 && i < soll.length - 1 && ist[i].equals(soll[i]))
    {
      i++;
    }
    falschesEncoding = true;
    meldungen.add(new ImportMeldung(false, 0, "", "",
        "Das Encoding " + gewaehltesEncoding + " passt vermutlich nicht. Aus \""
            + kurz(soll[i]) + "\" wird damit \"" + kurz(ist[i])
            + "\". Bitte abbrechen und beim Import als Encoding "
            + "\"Automatisch erkennen\" oder " + erkanntesEncoding
            + " wählen."));
  }

  /** Prüft Kopf und Zeilen. Fehler stehen vorn, dann nach Zeile sortiert. */
  List<ImportMeldung> pruefe() throws RemoteException
  {
    pruefeKopf();
    if (meldungen.stream().noneMatch(ImportMeldung::fehler))
    {
      pruefeZeilen();
    }
    List<ImportMeldung> ergebnis = new ArrayList<>(meldungen);
    ergebnis.sort(Comparator.comparing((ImportMeldung m) -> !m.fehler())
        .thenComparingInt(ImportMeldung::zeile));
    return ergebnis;
  }

  // ---- Kopfzeile ----

  private void pruefeKopf() throws RemoteException
  {
    List<String> kopf = tabelle.getKopf().werte();
    int kopfzeile = tabelle.getKopf().nummer();
    if (kopf.size() == 1)
    {
      meldungen.add(new ImportMeldung(true, kopfzeile, "", kurz(kopf.get(0)),
          "In der Kopfzeile stehen keine durch Semikolon getrennten Spalten. "
              + "Bitte in Excel als \"CSV (Trennzeichen-getrennt)\" speichern "
              + "und das Encoding prüfen."));
      return;
    }

    Set<String> bekannt = new LinkedHashSet<>(SPALTEN);
    for (Felddefinition f : liste(Felddefinition.class))
    {
      zusatzfelder.add(f);
      bekannt.add(klein("zusatzfeld_" + f.getName()));
    }
    for (Eigenschaft e : liste(Eigenschaft.class))
    {
      eigenschaften.add(e);
      bekannt.add(klein("eigenschaft_" + e.getBezeichnung()));
    }
    for (Beitragsgruppe bg : liste(Beitragsgruppe.class))
    {
      sekundaere.add(bg);
      bekannt.add(klein("sekundaer_" + bg.getBezeichnung()));
    }

    List<ImportMeldung> unbekannt = new ArrayList<>();
    Set<String> gesehen = new HashSet<>();
    for (int i = 0; i < kopf.size(); i++)
    {
      String name = kopf.get(i);
      String spalte = "(" + CsvTabelle.buchstabe(i) + ")";
      if (name.isEmpty())
      {
        pruefeSpalteOhneNamen(i, spalte, kopfzeile);
        continue;
      }
      if (!gesehen.add(klein(name)))
      {
        meldungen.add(new ImportMeldung(true, kopfzeile, name + " " + spalte,
            "", "Diese Spalte kommt mehrfach vor. Bitte eine davon löschen "
                + "oder umbenennen."));
      }
      else if (!bekannt.contains(klein(name)))
      {
        unbekannt.add(new ImportMeldung(false, kopfzeile, name + " " + spalte,
            "", "Diese Spalte kennt der Import nicht, ihr Inhalt wird nicht "
                + "übernommen. " + hinweisZuSpalte(name, bekannt)));
      }
    }
    if (unbekannt.size() == gesehen.size())
    {
      meldungen.add(new ImportMeldung(true, kopfzeile, "",
          kurz(String.join(";", kopf)),
          "Keine einzige Spalte ist bekannt. In der ersten Zeile müssen die "
              + "Spaltennamen stehen, zum Beispiel name;vorname;"
              + "beitragsgruppe;eintritt;geburtsdatum."));
      return;
    }
    meldungen.addAll(unbekannt);
    if (tabelle.getZeilen().isEmpty())
    {
      meldungen.add(new ImportMeldung(true, 0, "", "",
          "Unter der Kopfzeile stehen keine Mitglieder."));
    }
  }

  private void pruefeSpalteOhneNamen(int index, String spalte, int kopfzeile)
  {
    for (Zeile z : tabelle.getZeilen())
    {
      if (index < z.werte().size() && !z.werte().get(index).isEmpty())
      {
        meldungen.add(new ImportMeldung(false, kopfzeile, spalte, "",
            "Diese Spalte hat keine Überschrift, enthält aber Werte, zuerst "
                + "in Zeile " + z.nummer() + ". Sie werden nicht übernommen."));
        return;
      }
    }
  }

  private static String hinweisZuSpalte(String name, Set<String> bekannt)
  {
    String gesucht = vereinfacht(name);
    String beste = null;
    // Kurze Namen sind sich zu ähnlich, dort nur einen Tippfehler zulassen
    int abstand = gesucht.length() > 5 ? 3 : 2;
    for (String spalte : bekannt)
    {
      int a = abstand(gesucht, vereinfacht(spalte));
      if (a < abstand)
      {
        abstand = a;
        beste = spalte;
      }
    }
    if (beste != null)
    {
      return "Ist \"" + beste + "\" gemeint?";
    }
    if (klein(name).startsWith("zusatzfeld_"))
    {
      return "Das Zusatzfeld muss vor dem Import in den Einstellungen "
          + "angelegt werden.";
    }
    if (klein(name).startsWith("eigenschaft_"))
    {
      return "Die Eigenschaft muss vor dem Import angelegt werden.";
    }
    if (klein(name).startsWith("sekundaer_"))
    {
      return "Die Beitragsgruppe muss vor dem Import angelegt werden.";
    }
    return "Wenn sie nicht gebraucht wird, ist nichts zu tun.";
  }

  private static String vereinfacht(String name)
  {
    return klein(name).replace("ä", "ae").replace("ö", "oe").replace("ü", "ue")
        .replace("ß", "ss").replaceAll("[\\s._-]", "");
  }

  /** Levenshtein-Abstand */
  private static int abstand(String a, String b)
  {
    int[] vorher = new int[b.length() + 1];
    Arrays.setAll(vorher, i -> i);
    for (int i = 1; i <= a.length(); i++)
    {
      int[] jetzt = new int[b.length() + 1];
      jetzt[0] = i;
      for (int j = 1; j <= b.length(); j++)
      {
        int ersetzen = vorher[j - 1]
            + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1);
        jetzt[j] = Math.min(ersetzen, 1 + Math.min(vorher[j], jetzt[j - 1]));
      }
      vorher = jetzt;
    }
    return vorher[b.length()];
  }

  // ---- Zeilen ----

  /**
   * Schreibt 1985 statt 85 und leert ungültige Angaben, die kein Pflichtfeld
   * sind. Alle Prüfungen und der Import nutzen danach den neuen Wert.
   */
  private void bereinigeDatumsangaben() throws RemoteException
  {
    List<String> spalten = new ArrayList<>(DATUMSSPALTEN);
    for (Felddefinition f : zusatzfelder)
    {
      if (f.getDatentyp() == Datentyp.DATUM)
      {
        spalten.add("zusatzfeld_" + f.getName());
      }
    }
    for (Zeile z : tabelle.getZeilen())
    {
      zeile = z;
      for (String spalte : spalten)
      {
        String neu = MitgliederImport.ergaenzeJahr(wert(spalte), spalte);
        if (!neu.equals(wert(spalte)))
        {
          hinweis(spalte, "Das Jahr hat nur zwei Stellen. Übernommen wird "
              + neu + ".");
          tabelle.ergaenze(z, spalte, neu);
        }
        if (NUR_WARNUNG.contains(spalte) && !neu.isEmpty()
            && parse(neu) == null)
        {
          // Leere Zellen lassen hier den alten Wert stehen
          hinweis(spalte, "Das ist kein gültiges Datum, der Wert wird nicht "
              + "übernommen. Beim Ändern eines Mitglieds bleibt der alte Wert "
              + "stehen.");
          tabelle.ergaenze(z, spalte, "");
        }
      }
    }
  }

  private void pruefeZeilen() throws RemoteException
  {
    bereinigeDatumsangaben();
    for (Mitglied m : liste(Mitglied.class))
    {
      vorhandene
          .computeIfAbsent(schluessel(m.getName(), m.getVorname(),
              datum(m.getGeburtsdatum())), s -> new ArrayList<>())
          .add(m);
    }
    for (Zeile z : tabelle.getZeilen())
    {
      zeile = z;
      inDatei.computeIfAbsent(schluessel(), s -> new ArrayList<>())
          .add(z.nummer());
      Integer id = ganzzahl(wert("id"));
      if (id != null && id > 0)
      {
        ids.putIfAbsent(id, z.nummer());
      }
    }
    leseLaengen();
    merkeLokaleIds();
    pruefeAnzahlDerWerte();
    for (Zeile z : tabelle.getZeilen())
    {
      zeile = z;
      pruefeZeichen();
      pruefeLaengen();
      pruefeZeile();
    }
    if (!ohneId.isEmpty())
    {
      ursache = ursache();
      meldungen.add(ursache);
    }
    for (Map.Entry<String, List<Integer>> e : fehlendeSpalten.entrySet())
    {
      meldungen.add(new ImportMeldung(true, tabelle.getKopf().nummer(),
          e.getKey(), "", "Diese Spalte fehlt in der Datei. Sie wird "
              + "gebraucht für " + zeilen(e.getValue()) + "."
              + grund(e.getKey())));
    }
  }

  private void leseLaengen() throws RemoteException
  {
    Map<String, Integer> mitglied = laengen("mitglied");
    for (String spalte : SPALTEN)
    {
      // Der Staat wird als Kürzel gespeichert, darf aber ausgeschrieben sein
      if (mitglied.containsKey(spalte) && !spalte.equals("staat"))
      {
        laengen.put(spalte, mitglied.get(spalte));
      }
    }
    Integer feld = laengen("zusatzfelder").get("feld");
    for (Felddefinition f : zusatzfelder)
    {
      if (feld != null && f.getDatentyp() == Datentyp.ZEICHENFOLGE)
      {
        laengen.put("zusatzfeld_" + f.getName(), feld);
      }
    }
  }

  /** Länge aller Textspalten einer Tabelle. */
  @SuppressWarnings("unchecked")
  private static Map<String, Integer> laengen(String tabelle)
      throws RemoteException
  {
    return (Map<String, Integer>) Einstellungen.getDBService()
        .execute("SELECT * FROM " + tabelle + " WHERE 1 = 0", new Object[] {},
            rs -> {
              Map<String, Integer> ergebnis = new HashMap<>();
              ResultSetMetaData meta = rs.getMetaData();
              for (int i = 1; i <= meta.getColumnCount(); i++)
              {
                int typ = meta.getColumnType(i);
                if ((typ == Types.VARCHAR || typ == Types.CHAR)
                    && meta.getPrecision(i) > 0)
                {
                  ergebnis.put(klein(meta.getColumnName(i)),
                      meta.getPrecision(i));
                }
              }
              return ergebnis;
            });
  }

  private void pruefeLaengen()
  {
    for (Map.Entry<String, Integer> e : laengen.entrySet())
    {
      int laenge = wert(e.getKey()).length();
      // Bei IBAN, BIC und Geschlecht sagt die eigene Prüfung mehr
      if (laenge > e.getValue()
          && !List.of("iban", "bic", "geschlecht", "personenart")
              .contains(e.getKey()))
      {
        fehler(e.getKey(), "Der Text ist mit " + laenge + " Zeichen zu lang, "
            + "erlaubt sind " + e.getValue() + ".");
      }
    }
  }

  private void merkeLokaleIds()
  {
    for (Zeile z : tabelle.getZeilen())
    {
      zeile = z;
      Integer id = ganzzahl(wert("id"));
      if (id == null || id > 0)
      {
        continue;
      }
      Integer erste = lokaleIds.putIfAbsent(id, z.nummer());
      if (erste != null)
      {
        fehler("id", "Diese ID steht schon in Zeile " + erste
            + ". Jede ID darf nur einmal vorkommen.");
      }
    }
  }

  private void pruefeAnzahlDerWerte()
  {
    int spalten = tabelle.getKopf().werte().size();
    // Manche Programme beenden jede Zeile mit einem Semikolon
    boolean immerMehr = tabelle.getZeilen().stream()
        .allMatch(z -> z.werte().size() > spalten);
    for (Zeile z : tabelle.getZeilen())
    {
      int anzahl = z.werte().size();
      if (anzahl > spalten)
      {
        boolean mitInhalt = z.werte().subList(spalten, anzahl).stream()
            .anyMatch(w -> !w.isEmpty());
        if (mitInhalt || !immerMehr)
        {
          meldungen.add(new ImportMeldung(mitInhalt, z.nummer(), "", "",
              "Die Zeile hat " + anzahl + " Werte, die Kopfzeile nur "
                  + spalten + " Spalten. Vermutlich steht in einer Zelle ein "
                  + "Semikolon, dann sind alle Werte dahinter verschoben."));
        }
      }
      else if (anzahl < spalten)
      {
        meldungen.add(new ImportMeldung(false, z.nummer(), "", "",
            "Die Zeile hat nur " + anzahl + " von " + spalten
                + " Werten. Vermutlich ist sie abgeschnitten oder enthält "
                + "einen Zeilenumbruch."));
      }
    }
  }

  private void pruefeZeichen()
  {
    if (falschesEncoding)
    {
      // Ein Hinweis für die Datei genügt, sonst käme er für jede Zelle
      return;
    }
    List<String> kopf = tabelle.getKopf().werte();
    for (int i = 0; i < Math.min(kopf.size(), zeile.werte().size()); i++)
    {
      if (KAPUTT.matcher(zeile.werte().get(i)).find()
          && !kopf.get(i).isEmpty())
      {
        hinweis(kopf.get(i), "Hier sind vermutlich Umlaute falsch gelesen "
            + "worden. Bitte Encoding und Schreibweise prüfen.");
      }
    }
  }

  private void pruefeZeile() throws RemoteException
  {
    Mitglied vorhanden = null;
    Integer id = null;
    if (!wert("id").isEmpty())
    {
      id = pruefeGanzzahl("id");
      if (id == null)
      {
        return;
      }
      if (id > 0)
      {
        vorhanden = lade(id);
        if (vorhanden == null)
        {
          fehler("id", "Ein Mitglied mit dieser ID gibt es nicht. Für neue "
              + "Mitglieder die Zelle leer lassen.");
          return;
        }
      }
    }
    boolean neu = vorhanden == null;

    String typ = wert("adresstyp");
    if (typ.isEmpty())
    {
      typ = neu || hat("adresstyp") ? Mitgliedstyp.MITGLIED
          : vorhanden.getMitgliedstyp().getID();
    }
    else if (!gibtEs(Mitgliedstyp.class, typ))
    {
      fehler("adresstyp", "Diesen Mitgliedstyp gibt es nicht. 1 steht für "
          + "Mitglied, die übrigen Nummern stehen in den Einstellungen.");
    }
    boolean mitglied = typ.equals(Mitgliedstyp.MITGLIED);

    String personenart = wert("personenart");
    if (personenart.isEmpty())
    {
      personenart = neu || hat("personenart") ? "n"
          : vorhanden.getPersonenart();
    }
    else if (!personenart.equalsIgnoreCase("n")
        && !personenart.equalsIgnoreCase("j"))
    {
      fehler("personenart",
          "Erlaubt sind n (natürliche Person) und j (Firma oder Verein).");
    }
    boolean person = !personenart.equalsIgnoreCase("j");

    pflicht("name", neu, true);
    pflicht("vorname", neu, person);
    pflicht("beitragsgruppe", neu, mitglied);
    pruefeDaten(vorhanden, mitglied, person);
    pruefeZahler("voll_zahlerid", id);
    pruefeZahler("abweichende_zahlerid", id);
    pruefeZahlung(vorhanden, mitglied);
    pruefeKontakt();
    pruefeExterneNummer(vorhanden, mitglied);
    pruefeZusatzfelder();

    if (!wert("geschlecht").isEmpty()
        && !List.of("m", "w", "o").contains(klein(wert("geschlecht"))))
    {
      fehler("geschlecht",
          "Erlaubt sind m (männlich), w (weiblich) und o (ohne Angabe).");
    }
    if (neu)
    {
      pruefeDoppelt(typ);
    }
    else
    {
      pruefeLeereZellen(vorhanden, mitglied);
    }
  }

  private void pruefeDaten(Mitglied vorhanden, boolean mitglied,
      boolean person) throws RemoteException
  {
    boolean neu = vorhanden == null;
    LocalDate heute = LocalDate.now();

    if (mitglied)
    {
      pflicht("eintritt", neu, einstellung(Property.EINTRITTSDATUMPFLICHT));
    }
    LocalDate eintritt = pruefeDatum("eintritt");
    if (eintritt == null && !neu)
    {
      eintritt = datum(vorhanden.getEintritt());
    }
    LocalDate austritt = pruefeDatum("austritt");
    if (austritt != null && eintritt != null && !austritt.isAfter(eintritt))
    {
      fehler("austritt", "Der Austritt muss nach dem Eintritt am "
          + ANZEIGE.format(eintritt) + " liegen.");
    }
    pruefeDatum("kuendigung");
    LocalDate sterbetag = pruefeDatum("sterbetag");
    if (sterbetag != null && wert("austritt").isEmpty()
        && (neu || vorhanden.getAustritt() == null))
    {
      fehler("sterbetag", "Mit einem Sterbetag muss auch der Austritt "
          + "(Spalte austritt) gefüllt sein.");
    }

    pflicht("geburtsdatum", neu,
        person && einstellung(mitglied ? Property.GEBURTSDATUMPFLICHT
            : Property.NICHTMITGLIEDGEBURTSDATUMPFLICHT));
    LocalDate geburt = pruefeDatum("geburtsdatum");
    if (geburt != null && geburt.isAfter(heute))
    {
      fehler("geburtsdatum", "Das Datum liegt in der Zukunft.");
    }
    else if (geburt != null && person && sterbetag == null
        && geburt.isBefore(heute.minusYears(110)))
    {
      hinweis("geburtsdatum",
          "Die Person wäre über 110 Jahre alt. Bitte das Jahr prüfen.");
    }
  }

  private void pruefeZahler(String spalte, Integer eigeneId)
      throws RemoteException
  {
    if (wert(spalte).isEmpty())
    {
      return;
    }
    Integer id = pruefeGanzzahl(spalte);
    if (id == null)
    {
      return;
    }
    if (id.equals(eigeneId))
    {
      fehler(spalte, "Das Mitglied verweist hier auf sich selbst. Bitte die "
          + "Zelle leeren oder die ID des Zahlers eintragen.");
    }
    else if (id > 0 ? lade(id) == null : !lokaleIds.containsKey(id))
    {
      fehler(spalte, id > 0
          ? "Der Zahler wurde nicht gefunden. Ein Mitglied mit dieser ID gibt "
              + "es in OpenJVerein nicht."
          : "Der Zahler wurde nicht gefunden. Diese negative ID muss in der "
              + "Spalte id einer anderen Zeile stehen.");
    }
  }

  private void pruefeZahlung(Mitglied vorhanden, boolean mitglied)
      throws RemoteException
  {
    boolean neu = vorhanden == null;
    int zahlungsweg = neu || hat("zahlungsweg")
        ? (Integer) Einstellungen.getEinstellung(Property.ZAHLUNGSWEG)
        : vorhanden.getZahlungsweg();
    if (!wert("zahlungsweg").isEmpty())
    {
      Integer z = ganzzahl(wert("zahlungsweg"));
      if (z == null || Zahlungsweg.get(z) == null)
      {
        fehler("zahlungsweg", "Hier muss eine Nummer stehen: "
            + Zahlungsweg.getArray().stream()
                .map(w -> w.getKey() + " = " + w.getText())
                .collect(Collectors.joining(", "))
            + ".");
        zahlungsweg = Zahlungsweg.STANDARD;
      }
      else
      {
        zahlungsweg = z;
      }
    }
    boolean lastschrift = zahlungsweg == Zahlungsweg.BASISLASTSCHRIFT;

    int model = (Integer) Einstellungen.getEinstellung(Property.BEITRAGSMODEL);
    String rhythmus = wert("zahlungsrhythmus");
    if (model == Beitragsmodel.MONATLICH12631.getKey() && !rhythmus.isEmpty())
    {
      Integer r = ganzzahl(rhythmus);
      if (r == null ? Zahlungsrhythmus.getArray().stream()
          .noneMatch(z -> z.getText().equalsIgnoreCase(rhythmus))
          : Zahlungsrhythmus.get(r) == null)
      {
        fehler("zahlungsrhythmus",
            "Erlaubt sind " + Zahlungsrhythmus.getArray().stream()
                .map(z -> z.getKey() + " = " + z.getText())
                .collect(Collectors.joining(", ")) + ".");
      }
    }
    if (model == Beitragsmodel.FLEXIBEL.getKey()
        && !wert("zahlungstermin").isEmpty())
    {
      Integer t = ganzzahl(wert("zahlungstermin"));
      if (t == null || Zahlungstermin.getByKey(t) == null)
      {
        fehler("zahlungstermin",
            "Erlaubt sind " + Arrays.stream(Zahlungstermin.values())
                .map(z -> z.getKey() + " = " + z.getText())
                .collect(Collectors.joining(", ")) + ".");
      }
    }
    if (einstellung(Property.INDIVIDUELLEBEITRAEGE))
    {
      BigDecimal betrag = pruefeBetrag("individuellerbeitrag");
      if (betrag != null && betrag.signum() < 0)
      {
        fehler("individuellerbeitrag",
            "Der Beitrag darf nicht negativ sein.");
      }
    }

    pflicht("mandatdatum", neu, lastschrift);
    LocalDate mandat = pruefeDatum("mandatdatum");
    if (lastschrift && mandat != null && mandat.isAfter(LocalDate.now()))
    {
      fehler("mandatdatum", "Das Datum des Mandats liegt in der Zukunft.");
    }
    if (!wert("mandatversion").isEmpty())
    {
      pruefeGanzzahl("mandatversion");
    }
    int quelle = (Integer) Einstellungen
        .getEinstellung(Property.SEPAMANDATIDSOURCE);
    if (quelle == SepaMandatIdSource.INDIVIDUELL
        || quelle == SepaMandatIdSource.EXTERNE_MITGLIEDSNUMMER && !mitglied)
    {
      pflicht("mandatid", neu, lastschrift);
      if (wert("mandatid").length() > 35)
      {
        fehler("mandatid", "Erlaubt sind höchstens 35 Zeichen.");
      }
    }

    pflicht("iban", neu, lastschrift);
    if (GERUNDET.matcher(wert("iban")).matches())
    {
      fehler("iban", "Excel hat die Nummer gerundet, sie ist unvollständig. "
          + "Bitte die Spalte als Text formatieren und neu eintragen.");
    }
    else if (!wert("iban").isEmpty())
    {
      try
      {
        new IBAN(wert("iban").toUpperCase());
      }
      catch (SEPAException e)
      {
        fehler("iban", "Die IBAN ist ungültig. Bitte auf Zahlendreher und "
            + "fehlende Stellen prüfen.");
      }
    }
    if (!wert("bic").isEmpty())
    {
      try
      {
        new BIC(wert("bic"));
      }
      catch (SEPAException e)
      {
        fehler("bic", "Die BIC ist ungültig. Sie hat 8 oder 11 Zeichen, die "
            + "Zelle darf auch leer bleiben.");
      }
    }
  }

  private void pruefeKontakt()
  {
    if (!wert("email").isEmpty())
    {
      try
      {
        EmailValidator.isValid(wert("email"));
      }
      catch (AddressException e)
      {
        fehler("email", "Das ist keine gültige E-Mail-Adresse.");
      }
    }
    for (String spalte : List.of("telefonprivat", "telefondienstlich",
        "handy"))
    {
      String nummer = wert(spalte);
      if (GERUNDET.matcher(nummer).matches())
      {
        fehler(spalte, "Excel hat die Nummer gerundet, sie ist unvollständig. "
            + "Bitte die Spalte als Text formatieren und neu eintragen.");
      }
      else if (!nummer.isEmpty() && nummer.chars().noneMatch(Character::isDigit))
      {
        hinweis(spalte, "Das sieht nicht nach einer Telefonnummer aus. Sind "
            + "die Spalten verrutscht?");
      }
    }
    String staat = wert("staat");
    if (!staat.isEmpty() && Staat.getByKey(staat.toUpperCase()) == null
        && Staat.getByText(staat.toUpperCase()) == null)
    {
      fehler("staat", "Diesen Staat kennt OpenJVerein nicht. Möglich sind "
          + "das Kürzel (DE) oder der Name (Deutschland).");
    }
    boolean deutschland = staat.isEmpty() || staat.equalsIgnoreCase("de")
        || staat.equalsIgnoreCase("deutschland");
    String plz = wert("plz");
    if (deutschland && plz.matches("\\d{1,4}"))
    {
      hinweis("plz", "Deutsche Postleitzahlen haben fünf Stellen. Excel "
          + "entfernt führende Nullen, wenn die Spalte nicht als Text "
          + "formatiert ist.");
    }
  }

  private void pruefeExterneNummer(Mitglied vorhanden, boolean mitglied)
      throws RemoteException
  {
    if (!mitglied || !einstellung(Property.EXTERNEMITGLIEDSNUMMER))
    {
      return;
    }
    // Der Import verlangt die Nummer auch bei vorhandenen Mitgliedern
    pflicht("externemitgliedsnummer", true, true);
    String nummer = wert("externemitgliedsnummer");
    if (nummer.isEmpty())
    {
      return;
    }
    Integer andere = externeNummern.putIfAbsent(nummer, zeile.nummer());
    if (andere != null)
    {
      fehler("externemitgliedsnummer",
          "Diese Nummer steht schon in Zeile " + andere + ".");
      return;
    }
    DBIterator<Mitglied> it = Einstellungen.getDBService()
        .createList(Mitglied.class);
    it.addFilter("externemitgliedsnummer = ?", nummer);
    if (vorhanden != null)
    {
      it.addFilter("id != ?", vorhanden.getID());
    }
    if (it.hasNext())
    {
      fehler("externemitgliedsnummer",
          "Diese Nummer hat schon ein anderes Mitglied.");
    }
  }

  private void pruefeZusatzfelder() throws RemoteException
  {
    for (Felddefinition f : zusatzfelder)
    {
      String spalte = "zusatzfeld_" + f.getName();
      String wert = wert(spalte);
      if (wert.isEmpty())
      {
        continue;
      }
      switch (f.getDatentyp())
      {
        case Datentyp.DATUM:
          pruefeDatum(spalte);
          break;
        case Datentyp.GANZZAHL:
          pruefeGanzzahl(spalte);
          break;
        case Datentyp.WAEHRUNG:
          pruefeBetrag(spalte);
          break;
        case Datentyp.JANEIN:
          if (!List.of("ja", "nein", "true", "false", "x")
              .contains(klein(wert)))
          {
            fehler(spalte, "Erlaubt sind ja, nein und x.");
          }
          break;
        default:
          break;
      }
    }
  }

  /**
   * Sucht neue Mitglieder, die es schon gibt. Eindeutige Treffer sammelt
   * {@link #getTreffer()}, dort kann der Import nachfragen.
   */
  private void pruefeDoppelt(String typ) throws RemoteException
  {
    if (wert("name").isEmpty())
    {
      return;
    }
    String person = wert("name") + ", " + wert("vorname");
    int erste = inDatei.get(schluessel()).get(0);
    if (erste != zeile.nummer())
    {
      meldungen.add(new ImportMeldung(false, zeile.nummer(), "", person,
          "Dieses Mitglied steht mit demselben Namen und Geburtsdatum schon "
              + "in Zeile " + erste + ". Es würde doppelt angelegt."));
    }
    List<Mitglied> gefunden = vorhandene.getOrDefault(schluessel(), List.of());
    if (gefunden.isEmpty())
    {
      return;
    }
    ohneId.add(zeile.nummer());
    String hindernis = null;
    Mitglied m = gefunden.get(0);
    if (gefunden.size() > 1)
    {
      hindernis = "Es gibt dort " + gefunden.size() + " davon.";
    }
    else if (inDatei.get(schluessel()).size() > 1)
    {
      hindernis = "In der Datei steht es mehrfach.";
    }
    else if (geburtsdatum() == null)
    {
      hindernis = "Ohne Geburtsdatum ist nicht sicher, ob es dieselbe Person "
          + "ist.";
    }
    else if (ids.containsKey(Integer.valueOf(m.getID())))
    {
      hindernis = "Es wird schon in Zeile " + ids.get(Integer.valueOf(m.getID()))
          + " geändert.";
    }
    else if (!m.getMitgliedstyp().getID().equals(typ))
    {
      hindernis = "Es hat dort einen anderen Mitgliedstyp.";
    }
    if (hindernis == null)
    {
      treffer.add(new ImportTreffer(zeile.nummer(), m.getID(),
          person + ", geboren am " + ANZEIGE.format(geburtsdatum())));
      return;
    }
    meldungen.add(new ImportMeldung(false, zeile.nummer(), "", person,
        "Ein Mitglied mit diesem Namen und Geburtsdatum gibt es schon in "
            + "OpenJVerein. " + hindernis + " Es würde doppelt angelegt. Zum "
            + "Ändern die richtige ID in die Spalte id eintragen: "
            + gefunden.stream().map(MitgliederImportPruefung::id)
                .collect(Collectors.joining(" oder "))
            + "."));
  }

  private static String id(Mitglied m)
  {
    try
    {
      return m.getID();
    }
    catch (RemoteException e)
    {
      throw new IllegalStateException(e);
    }
  }

  private ImportMeldung ursache()
  {
    int index = tabelle.indexOf("id");
    return new ImportMeldung(false, tabelle.getKopf().nummer(),
        index < 0 ? "id" : "id (" + CsvTabelle.buchstabe(index) + ")", "",
        (index < 0 ? "Die Spalte id fehlt in der Datei. "
            : "In der Spalte id fehlt die ID aus OpenJVerein. ")
            + "Nur an der ID erkennt der Import ein vorhandenes Mitglied, "
            + "ohne sie legt er ein neues an. Schon vorhanden sind die "
            + "Mitglieder aus " + zeilen(ohneId) + ".");
  }

  /**
   * Eindeutig erkannte Mitglieder, für die in der Datei die ID fehlt. Mit einem
   * falschen Encoding gibt es keine, sonst würden Umlaute überschrieben.
   */
  List<ImportTreffer> getTreffer()
  {
    return falschesEncoding ? List.of() : treffer;
  }

  /** Hinweis auf die fehlenden IDs, null wenn keine gebraucht wird. */
  ImportMeldung getUrsache()
  {
    return ursache;
  }

  // ---- Leere Zellen bei vorhandenen Mitgliedern ----

  /** Meldet Werte, die der Import wegen einer leeren Zelle verändert. */
  private void pruefeLeereZellen(Mitglied m, boolean mitglied)
      throws RemoteException
  {
    leer("anrede", m.getAnrede(), "");
    leer("adressierungszusatz", m.getAdressierungszusatz(), "");
    leer("strasse", m.getStrasse(), "");
    leer("plz", m.getPlz(), "");
    leer("ort", m.getOrt(), "");
    leer("adresstyp", m.getMitgliedstyp().getID(), Mitgliedstyp.MITGLIED);
    leer("personenart", klein(m.getPersonenart()), "n");
    leer("geschlecht", m.getGeschlecht(), "o");
    leer("mandatversion", text(m.getMandatVersion()), "0");
    leer("zahlungsweg", text(m.getZahlungsweg()),
        text(Einstellungen.getEinstellung(Property.ZAHLUNGSWEG)));
    if (einstellung(Property.INDIVIDUELLEBEITRAEGE))
    {
      leer("individuellerbeitrag", text(m.getIndividuellerBeitrag()), "");
    }
    int model = (Integer) Einstellungen.getEinstellung(Property.BEITRAGSMODEL);
    if (model == Beitragsmodel.MONATLICH12631.getKey()
        && m.getZahlungsrhythmus() != null)
    {
      leer("zahlungsrhythmus", text(m.getZahlungsrhythmus().getKey()),
          text(Einstellungen.getEinstellung(Property.ZAHLUNGSRHYTMUS)));
    }
    if (model == Beitragsmodel.FLEXIBEL.getKey()
        && m.getZahlungstermin() != null)
    {
      leer("zahlungstermin", text(m.getZahlungstermin().getKey()),
          text(Zahlungstermin.MONATLICH.getKey()));
    }

    for (Felddefinition f : zusatzfelder)
    {
      String spalte = "zusatzfeld_" + f.getName();
      if (istLeer(spalte))
      {
        Zusatzfelder z = erstes(Zusatzfelder.class, m, "felddefinition", f);
        leer(spalte, z == null ? "" : z.getString(), "");
      }
    }
    for (Eigenschaft e : eigenschaften)
    {
      String spalte = "eigenschaft_" + e.getBezeichnung();
      if (istLeer(spalte)
          && erstes(Eigenschaften.class, m, "eigenschaft", e) != null)
      {
        leer(spalte, "ja", "");
      }
    }
    for (Beitragsgruppe bg : sekundaere)
    {
      String spalte = "sekundaer_" + bg.getBezeichnung();
      if (mitglied && istLeer(spalte) && erstes(SekundaereBeitragsgruppe.class,
          m, "beitragsgruppe", bg) != null)
      {
        leer(spalte, "ja", "");
      }
    }
  }

  private boolean istLeer(String spalte)
  {
    return hat(spalte) && wert(spalte).isEmpty();
  }

  private void leer(String spalte, String bisher, String danach)
  {
    if (!istLeer(spalte) || bisher == null || bisher.isEmpty()
        || bisher.equals(danach))
    {
      return;
    }
    hinweis(spalte, "Die Zelle ist leer, der bisherige Wert \"" + kurz(bisher)
        + "\" von " + wer() + (danach.isEmpty() ? " wird gelöscht."
            : " wird durch \"" + danach + "\" ersetzt."));
  }

  private String wer()
  {
    return wert("name").isEmpty() ? "Mitglied " + wert("id")
        : wert("name") + ", " + wert("vorname");
  }

  private static String text(Object wert)
  {
    return wert == null ? "" : wert.toString();
  }

  private static <T extends DBObject> T erstes(Class<T> typ, Mitglied m,
      String spalte, DBObject wert) throws RemoteException
  {
    DBIterator<T> it = Einstellungen.getDBService().createList(typ);
    it.addFilter("mitglied = ?", m.getID());
    it.addFilter(spalte + " = ?", wert.getID());
    return it.hasNext() ? it.next() : null;
  }

  // ---- Hilfen ----

  private boolean hat(String spalte)
  {
    return tabelle.hat(spalte);
  }

  /** Inhalt der Zelle, leer wenn die Spalte fehlt. */
  private String wert(String spalte)
  {
    return tabelle.wert(zeile, spalte);
  }

  private void fehler(String spalte, String text)
  {
    melde(true, spalte, text);
  }

  private void hinweis(String spalte, String text)
  {
    melde(false, spalte, text);
  }

  private void melde(boolean fehler, String spalte, String text)
  {
    meldungen.add(new ImportMeldung(fehler, zeile.nummer(),
        spalte + " (" + CsvTabelle.buchstabe(tabelle.indexOf(spalte)) + ")",
        kurz(wert(spalte)), text));
  }

  /**
   * Meldet eine leere Pflichtzelle. Fehlt die ganze Spalte, ist das nur bei
   * neuen Mitgliedern ein Fehler, bei vorhandenen bleibt der alte Wert.
   */
  private void pflicht(String spalte, boolean neu, boolean noetig)
  {
    if (!noetig)
    {
      return;
    }
    if (!hat(spalte))
    {
      if (neu)
      {
        fehlendeSpalten.computeIfAbsent(spalte, s -> new ArrayList<>())
            .add(zeile.nummer());
      }
    }
    else if (wert(spalte).isEmpty())
    {
      fehler(spalte, "Die Zelle ist leer, hier wird ein Wert gebraucht."
          + grund(spalte));
    }
  }

  /** Wann ist die Spalte ein Pflichtfeld? */
  private static String grund(String spalte)
  {
    switch (spalte)
    {
      case "iban":
      case "mandatid":
      case "mandatdatum":
        return " Pflichtfeld bei Zahlungsweg Basislastschrift.";
      case "eintritt":
      case "geburtsdatum":
      case "externemitgliedsnummer":
        return " Pflichtfeld laut Einstellungen.";
      case "vorname":
        return " Pflichtfeld bei natürlichen Personen.";
      case "beitragsgruppe":
        return " Pflichtfeld bei Mitgliedern.";
      default:
        return " Pflichtfeld.";
    }
  }

  private LocalDate pruefeDatum(String spalte)
  {
    String wert = wert(spalte);
    if (wert.isEmpty())
    {
      return null;
    }
    // Zweistellige Jahre sind hier schon ergänzt, wenn es den Tag gibt
    if (!wert.matches("\\d{1,2}\\.\\d{1,2}\\.(\\d{2}|\\d{4})"))
    {
      fehler(spalte, "Das ist kein lesbares Datum. Bitte als TT.MM.JJJJ "
          + "schreiben, zum Beispiel 24.12.1985.");
      return null;
    }
    try
    {
      return LocalDate.parse(wert, DATUM);
    }
    catch (DateTimeParseException e)
    {
      fehler(spalte, "Diesen Tag gibt es im Kalender nicht.");
      return null;
    }
  }

  private Integer pruefeGanzzahl(String spalte)
  {
    Integer zahl = ganzzahl(wert(spalte));
    if (zahl == null)
    {
      fehler(spalte, "Hier muss eine ganze Zahl stehen.");
    }
    return zahl;
  }

  private BigDecimal pruefeBetrag(String spalte)
  {
    if (wert(spalte).isEmpty())
    {
      return null;
    }
    try
    {
      return new BigDecimal(wert(spalte).replace(",", "."));
    }
    catch (NumberFormatException e)
    {
      fehler(spalte, "Das ist kein lesbarer Betrag. Bitte ohne "
          + "Tausenderpunkt und Währung schreiben, zum Beispiel 1250,50.");
      return null;
    }
  }

  private static Integer ganzzahl(String wert)
  {
    return CsvTabelle.ganzzahl(wert);
  }

  private static boolean einstellung(Property property) throws RemoteException
  {
    return (Boolean) Einstellungen.getEinstellung(property);
  }

  private static Mitglied lade(int id) throws RemoteException
  {
    try
    {
      return Einstellungen.getDBService().createObject(Mitglied.class,
          Integer.toString(id));
    }
    catch (ObjectNotFoundException e)
    {
      return null;
    }
  }

  private static boolean gibtEs(Class<? extends DBObject> typ, String id)
      throws RemoteException
  {
    if (ganzzahl(id) == null)
    {
      return false;
    }
    try
    {
      Einstellungen.getDBService().createObject(typ, id);
      return true;
    }
    catch (ObjectNotFoundException e)
    {
      return false;
    }
  }

  private static <T extends DBObject> List<T> liste(Class<T> typ)
      throws RemoteException
  {
    List<T> ergebnis = new ArrayList<>();
    DBIterator<T> it = Einstellungen.getDBService().createList(typ);
    while (it.hasNext())
    {
      ergebnis.add(it.next());
    }
    return ergebnis;
  }

  private static LocalDate datum(Date datum)
  {
    return datum == null ? null
        : new Date(datum.getTime()).toInstant().atZone(ZoneId.systemDefault())
            .toLocalDate();
  }

  /** Geburtsdatum der Zeile, null wenn es fehlt oder ungültig ist. */
  private LocalDate geburtsdatum()
  {
    return parse(wert("geburtsdatum"));
  }

  private static LocalDate parse(String wert)
  {
    try
    {
      return LocalDate.parse(wert, DATUM);
    }
    catch (DateTimeParseException e)
    {
      return null;
    }
  }

  private String schluessel()
  {
    return schluessel(wert("name"), wert("vorname"), geburtsdatum());
  }

  private static String schluessel(String name, String vorname,
      LocalDate geburt)
  {
    return klein(name) + "|" + klein(vorname) + "|" + geburt;
  }

  /** "Zeile 2, 3, 4", bei vielen Zeilen gekürzt. */
  static String zeilen(List<Integer> zeilen)
  {
    String text = zeilen.stream().limit(ZEILEN_IN_MELDUNG).map(String::valueOf)
        .collect(Collectors.joining(", ", "Zeile ", ""));
    int rest = zeilen.size() - ZEILEN_IN_MELDUNG;
    return rest > 0 ? text + " und " + rest + " weitere" : text;
  }

  private static String kurz(String text)
  {
    return text.length() > 60 ? text.substring(0, 60) + "..." : text;
  }

  private static String klein(String text)
  {
    return text == null ? "" : text.toLowerCase(Locale.ROOT);
  }
}
