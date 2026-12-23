package radsport;

import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import de.willuhn.util.ApplicationException;

/**
 * Bestandserhebung des Landessportbunds NRW im „LSB-Format“ (CSV). Gemeldet
 * werden alle Mitglieder am 1. Januar, einmal als Gesamtzahl des Vereins
 * (A-Zahl) und einmal beim Fachverband. Setzt voraus, dass der ganze Verein zu
 * einem einzigen Fachverband gehört.
 */
final class LsbMeldung
{
  /** Kennziffer der A-Zahl. */
  private static final String GESAMT = "9900";

  /** Schlüssel „Jahrgang;Geschlecht“, Jahrgänge aufsteigend. */
  private final Map<String, Integer> zahlen = new TreeMap<>();

  /** Mitglieder, die so nicht gemeldet werden können. */
  final List<String> fehlend = new ArrayList<>();

  /** Vereine und Firmen, sie haben keinen Jahrgang. */
  final List<String> juristisch = new ArrayList<>();

  LsbMeldung(Connection conn, int jahr) throws SQLException
  {
    Date stichtag = Date.valueOf(LocalDate.of(jahr, 1, 1));
    try (PreparedStatement ps = conn.prepareStatement("SELECT name, vorname, "
        + "personenart, geburtsdatum, geschlecht FROM mitglied "
        + "WHERE adresstyp = 1 AND (eintritt IS NULL OR eintritt <= ?) "
        + "AND (austritt IS NULL OR austritt > ?) "
        + "AND (sterbetag IS NULL OR sterbetag > ?) ORDER BY name, vorname"))
    {
      for (int i = 1; i <= 3; i++)
      {
        ps.setDate(i, stichtag);
      }
      try (ResultSet rs = ps.executeQuery())
      {
        while (rs.next())
        {
          String vorname = rs.getString("vorname");
          String name = rs.getString("name")
              + (vorname == null || vorname.isEmpty() ? "" : ", " + vorname);
          Date geboren = rs.getDate("geburtsdatum");
          if ("j".equalsIgnoreCase(rs.getString("personenart")))
          {
            juristisch.add(name);
          }
          else if (geboren == null)
          {
            fehlend.add(name + ": Geburtsdatum fehlt");
          }
          else if (geboren.after(stichtag)
              || geboren.toLocalDate().getYear() < 1900)
          {
            fehlend.add(name + ": Geburtsdatum prüfen");
          }
          else
          {
            zahlen.merge(geboren.toLocalDate().getYear() + ";"
                + geschlecht(rs.getString("geschlecht")), 1, Integer::sum);
          }
        }
      }
    }
  }

  /** Der LSB kennt m, w, d und k (keine Angabe). */
  private static String geschlecht(String wert)
  {
    String g = wert == null ? "" : wert.trim().toLowerCase(Locale.ROOT);
    return List.of("m", "w", "d").contains(g) ? g : "k";
  }

  int anzahl(String geschlecht)
  {
    return zahlen.entrySet().stream()
        .filter(e -> e.getKey().endsWith(";" + geschlecht))
        .mapToInt(Map.Entry::getValue).sum();
  }

  int gesamt()
  {
    return zahlen.values().stream().mapToInt(Integer::intValue).sum();
  }

  /** Prüft die Kennziffer, die der Verein im Vereinsportal nachsieht. */
  static String pruefeVerband(String eingabe) throws ApplicationException
  {
    String v = eingabe == null ? ""
        : eingabe.trim().toUpperCase(Locale.ROOT);
    if (!v.matches("[0-9]{3}[0-9A-Z]") || v.equals(GESAMT)
        || v.equals("0000"))
    {
      throw new ApplicationException("Bitte die vierstellige Kennziffer eures "
          + "Fachverbands eintragen. Sie steht im Vereinsportal des LSB unter "
          + "Vereinsangaben, Sportarten.");
    }
    return v;
  }

  String csv(String verband) throws ApplicationException
  {
    String v = pruefeVerband(verband);
    if (!fehlend.isEmpty())
    {
      throw new ApplicationException("Bei " + fehlend.size() + " Mitgliedern "
          + "fehlt das Geburtsdatum oder es stimmt nicht. Bitte zuerst "
          + "korrigieren, sonst fehlen sie in der Meldung.");
    }
    if (zahlen.isEmpty())
    {
      throw new ApplicationException("Es gibt keine Mitglieder zu melden.");
    }
    StringBuilder s = new StringBuilder(
        "Fachverband;Jahrgang;Geschlecht;Anzahl\r\n");
    for (String kennziffer : List.of(GESAMT, v))
    {
      zahlen.forEach((k, n) -> s.append(kennziffer).append(';').append(k)
          .append(';').append(n).append("\r\n"));
    }
    return s.toString();
  }

  /** Ab Juli geht es um die Meldung im nächsten Jahr. */
  static int naechstesJahr()
  {
    LocalDate heute = LocalDate.now();
    return heute.getYear() + (heute.getMonthValue() >= 7 ? 1 : 0);
  }
}
