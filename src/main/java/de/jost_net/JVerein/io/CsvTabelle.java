package de.jost_net.JVerein.io;

import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import de.willuhn.util.ApplicationException;

/**
 * Eine CSV-Datei im Speicher, mit Semikolon als Trennzeichen und der ersten
 * nicht leeren Zeile als Kopfzeile. Die Methoden heißen wie im ResultSet, eine
 * fehlende Spalte führt wie dort zu einer SQLException.
 * <p>
 * Zeilennummern sind immer die Nummern, die auch Excel anzeigt: Kopfzeile und
 * leere Zeilen zählen mit, ein Zeilenumbruch in einer Zelle nicht. Leere Zeilen
 * werden beim Lesen übersprungen.
 */
class CsvTabelle
{
  static final char TRENNZEICHEN = ';';

  /** Eine Zeile der Datei. Die Anzahl der Werte kann vom Kopf abweichen. */
  record Zeile(int nummer, List<String> werte)
  {
    boolean istLeer()
    {
      return werte.stream().allMatch(String::isBlank);
    }
  }

  private final Zeile kopf;

  private final List<Zeile> zeilen = new ArrayList<>();

  /** Zeilennummer -> Spalte -> Wert, der nicht aus der Datei stammt */
  private final Map<Integer, Map<String, String>> ergaenzt = new HashMap<>();

  private int position = -1;

  CsvTabelle(File file, String encoding)
      throws IOException, ApplicationException
  {
    this(lies(file, encoding));
  }

  CsvTabelle(String text) throws ApplicationException
  {
    for (Zeile zeile : zerlege(text))
    {
      if (!zeile.istLeer())
      {
        zeilen.add(zeile);
      }
    }
    if (zeilen.isEmpty())
    {
      throw new ApplicationException("Die Datei ist leer.");
    }
    kopf = zeilen.remove(0);
  }

  private CsvTabelle(CsvTabelle andere)
  {
    kopf = andere.kopf;
    zeilen.addAll(andere.zeilen);
  }

  /**
   * Dieselbe Tabelle mit den IDs vorhandener Mitglieder. Verweise auf eine
   * ersetzte lokale ID zeigen danach auf das vorhandene Mitglied.
   *
   * @param ids
   *          Zeilennummer -> ID in der Datenbank
   */
  CsvTabelle mitIds(Map<Integer, String> ids)
  {
    CsvTabelle neu = new CsvTabelle(this);
    Map<Integer, String> lokale = new HashMap<>();
    for (Zeile zeile : zeilen)
    {
      String id = ids.get(zeile.nummer());
      if (id != null)
      {
        Integer alt = ganzzahl(wert(zeile, "id"));
        if (alt != null)
        {
          lokale.put(alt, id);
        }
        neu.ergaenze(zeile, "id", id);
      }
    }
    for (Zeile zeile : zeilen)
    {
      for (String spalte : List.of("voll_zahlerid", "abweichende_zahlerid"))
      {
        String id = lokale.get(ganzzahl(wert(zeile, spalte)));
        if (id != null)
        {
          neu.ergaenze(zeile, spalte, id);
        }
      }
    }
    return neu;
  }

  /** Ersetzt den Wert einer Zelle, die Datei bleibt unverändert. */
  void ergaenze(Zeile zeile, String spalte, String wert)
  {
    ergaenzt.computeIfAbsent(zeile.nummer(), n -> new HashMap<>()).put(spalte,
        wert);
  }

  static Integer ganzzahl(String wert)
  {
    try
    {
      return Integer.valueOf(wert);
    }
    catch (NumberFormatException e)
    {
      return null;
    }
  }

  /** Liest die Datei ohne die unsichtbare Markierung (BOM) am Anfang. */
  static String lies(File file, String encoding) throws IOException
  {
    String text = new String(Files.readAllBytes(file.toPath()),
        Charset.forName(encoding));
    return text.startsWith("\uFEFF") ? text.substring(1) : text;
  }

  private static List<Zeile> zerlege(String text) throws ApplicationException
  {
    List<Zeile> ergebnis = new ArrayList<>();
    List<String> werte = new ArrayList<>();
    StringBuilder wert = new StringBuilder();
    boolean inAnfuehrung = false;
    boolean warInAnfuehrung = false;
    int nummer = 1;
    for (int i = 0; i < text.length(); i++)
    {
      char c = text.charAt(i);
      if (inAnfuehrung)
      {
        if (c != '"')
        {
          wert.append(c);
        }
        else if (i + 1 < text.length() && text.charAt(i + 1) == '"')
        {
          wert.append(c);
          i++;
        }
        else
        {
          inAnfuehrung = false;
          warInAnfuehrung = true;
        }
      }
      else if (c == TRENNZEICHEN || c == '\n' || c == '\r')
      {
        werte.add(wert.toString().trim());
        wert.setLength(0);
        warInAnfuehrung = false;
        if (c != TRENNZEICHEN)
        {
          if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n')
          {
            i++;
          }
          ergebnis.add(new Zeile(nummer++, werte));
          werte = new ArrayList<>();
        }
      }
      else if (warInAnfuehrung)
      {
        if (!Character.isWhitespace(c))
        {
          throw anfuehrungszeichen(nummer, werte.size());
        }
      }
      else if (c == '"' && wert.toString().isBlank())
      {
        wert.setLength(0);
        inAnfuehrung = true;
      }
      else
      {
        wert.append(c);
      }
    }
    if (inAnfuehrung)
    {
      throw anfuehrungszeichen(nummer, werte.size());
    }
    werte.add(wert.toString().trim());
    ergebnis.add(new Zeile(nummer, werte));
    return ergebnis;
  }

  private static ApplicationException anfuehrungszeichen(int nummer, int spalte)
  {
    return new ApplicationException("Zeile " + nummer + ", Spalte "
        + buchstabe(spalte)
        + ": Zu einem Anführungszeichen (\") am Anfang der Zelle fehlt das "
        + "passende am Ende. Ab hier lässt sich die Datei nicht lesen. Bitte "
        + "das Anführungszeichen in dieser Zelle entfernen.");
  }

  /** Bezeichnung der Spalte in Excel: 0 = A, 26 = AA */
  static String buchstabe(int index)
  {
    String ergebnis = "";
    for (int i = index; i >= 0; i = i / 26 - 1)
    {
      ergebnis = (char) ('A' + i % 26) + ergebnis;
    }
    return ergebnis;
  }

  Zeile getKopf()
  {
    return kopf;
  }

  /** Alle Zeilen mit Inhalt, ohne Kopfzeile. */
  List<Zeile> getZeilen()
  {
    return zeilen;
  }

  /** Index der Spalte oder -1, Groß- und Kleinschreibung ist egal. */
  int indexOf(String spalte)
  {
    for (int i = 0; i < kopf.werte().size(); i++)
    {
      if (kopf.werte().get(i).toLowerCase(Locale.ROOT)
          .equals(spalte.toLowerCase(Locale.ROOT)))
      {
        return i;
      }
    }
    return -1;
  }

  /** Gibt es die Spalte in der Datei oder wurde sie ergänzt? */
  boolean hat(String spalte)
  {
    return indexOf(spalte) >= 0 || ergaenzt.values().stream()
        .anyMatch(werte -> werte.containsKey(spalte));
  }

  /** Inhalt der Zelle, leer wenn die Spalte fehlt. */
  String wert(Zeile zeile, String spalte)
  {
    String wert = ergaenzt.getOrDefault(zeile.nummer(), Map.of()).get(spalte);
    if (wert != null)
    {
      return wert;
    }
    int index = indexOf(spalte);
    return index < 0 || index >= zeile.werte().size() ? ""
        : zeile.werte().get(index);
  }

  /** Stammt die ID der aktuellen Zeile nicht aus der Datei? */
  boolean istIdErgaenzt()
  {
    return ergaenzt.getOrDefault(getRow(), Map.of()).containsKey("id");
  }

  void findColumn(String spalte) throws SQLException
  {
    if (!hat(spalte))
    {
      throw new SQLException("Spalte nicht vorhanden: " + spalte);
    }
  }

  /** Inhalt der Zelle in der aktuellen Zeile, leer statt null. */
  String getString(String spalte) throws SQLException
  {
    findColumn(spalte);
    return wert(zeilen.get(position), spalte);
  }

  void beforeFirst()
  {
    position = -1;
  }

  boolean next()
  {
    if (position + 1 >= zeilen.size())
    {
      return false;
    }
    position++;
    return true;
  }

  /** Zeilennummer der aktuellen Zeile wie in Excel. */
  int getRow()
  {
    return zeilen.get(position).nummer();
  }

  /** Geht zur Zeile mit dieser Nummer. */
  boolean absolute(int nummer)
  {
    for (int i = 0; i < zeilen.size(); i++)
    {
      if (zeilen.get(i).nummer() == nummer)
      {
        position = i;
        return true;
      }
    }
    return false;
  }
}
