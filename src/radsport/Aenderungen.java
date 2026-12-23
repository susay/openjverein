package radsport;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Vergleicht zwei Datenbestände und überträgt die Unterschiede in einen
 * dritten. Arbeitet spaltenweise und ohne Kenntnis der einzelnen Felder, damit
 * neue Felder in OpenJVerein keine Anpassung brauchen.
 */
final class Aenderungen
{
  /**
   * Übertragene Tabelle. Einträge ohne fachlichen Schlüssel werden über die id
   * erkannt.
   */
  private record Tabelle(String name, String text, List<String> schluessel)
  {
    boolean ueberId()
    {
      return schluessel.equals(List.of("ID"));
    }
  }

  private static final Tabelle MITGLIED = new Tabelle("MITGLIED",
      "Mitgliedsdaten", List.of("ID"));

  /** Alles, was zu einem Mitglied gehört und der GF pflegt. */
  private static final List<Tabelle> ANHANG = List.of(
      new Tabelle("ZUSATZFELDER", "Zusatzfeld",
          List.of("MITGLIED", "FELDDEFINITION")),
      new Tabelle("EIGENSCHAFTEN", "Eigenschaft",
          List.of("MITGLIED", "EIGENSCHAFT")),
      new Tabelle("SEKUNDAEREBEITRAGSGRUPPE", "Weitere Beitragsgruppe",
          List.of("MITGLIED", "BEITRAGSGRUPPE")),
      new Tabelle("MITGLIEDNEXTBGRUPPE", "Künftige Beitragsgruppe",
          List.of("ID")),
      new Tabelle("WIEDERVORLAGE", "Wiedervorlage", List.of("ID")),
      new Tabelle("LEHRGANG", "Lehrgang", List.of("ID")),
      new Tabelle("ARBEITSEINSATZ", "Arbeitseinsatz", List.of("ID")));

  /** Verweise auf Stammdaten, die nur im Hauptbestand angelegt werden. */
  private static final Map<String, String> STAMMDATEN = Map.of(
      "FELDDEFINITION", "Zusatzfelder", "EIGENSCHAFT", "Eigenschaften",
      "BEITRAGSGRUPPE", "Beitragsgruppen", "ADRESSTYP", "Mitgliedstypen",
      "LEHRGANGSART", "Lehrgangsarten");

  /** Verweise von Mitglied zu Mitglied. */
  private static final Set<String> VERWEISE = Set.of("MITGLIED", "ZAHLERID",
      "ALTZAHLER");

  /** Ändert OpenJVerein ohne Zutun des Benutzers. */
  private static final Set<String> NEBENSACHE = Set.of("LETZTEAENDERUNG",
      "EINGABEDATUM");

  enum Art
  {
    NEU, GEAENDERT, GELOESCHT
  }

  /** Ein Eintrag mit altem und neuem Wert je Spalte. Leer ist "". */
  record Aenderung(Art art, String tabelle, String schluessel, String person,
      Map<String, String> alt, Map<String, String> neu)
  {
  }

  final List<Aenderung> liste = new ArrayList<>();

  /** Was der Austausch nicht überträgt oder der Kassierer prüfen soll. */
  final List<String> hinweise = new ArrayList<>();

  // ---------------------------------------------------------------- Vergleich

  static Aenderungen vergleiche(Connection basis, Connection jetzt)
      throws SQLException
  {
    Aenderungen erg = new Aenderungen();
    Map<String, Map<String, String>> vorher = lies(basis, MITGLIED);
    Map<String, Map<String, String>> nachher = lies(jetzt, MITGLIED);
    Set<String> fehlend = vorher.keySet().stream()
        .filter(id -> !nachher.containsKey(id)).collect(Collectors.toSet());
    for (String id : fehlend)
    {
      erg.hinweise.add("Beim GF gelöscht, im Hauptbestand noch vorhanden: "
          + person(vorher.get(id)));
    }
    erg.vergleiche(MITGLIED, vorher, nachher, Set.of("ID"), fehlend, nachher);
    for (Tabelle t : ANHANG)
    {
      Map<String, Map<String, String>> a = lies(basis, t);
      a.values().removeIf(z -> fehlend.contains(z.get("MITGLIED")));
      erg.vergleiche(t, a, lies(jetzt, t), Set.of(), Set.of(), nachher);
    }
    erg.pruefeStammdaten(basis, jetzt);
    erg.pruefeUebriges(basis, jetzt);
    return erg;
  }

  private void vergleiche(Tabelle t, Map<String, Map<String, String>> vorher,
      Map<String, Map<String, String>> nachher, Set<String> ohneSpalten,
      Set<String> ohneZeilen, Map<String, Map<String, String>> personen)
  {
    for (Map.Entry<String, Map<String, String>> e : nachher.entrySet())
    {
      Map<String, String> neu = e.getValue();
      Map<String, String> alt = vorher.get(e.getKey());
      String wer = person(
          personen.get(neu.get(t == MITGLIED ? "ID" : "MITGLIED")));
      if (alt == null)
      {
        Map<String, String> voll = new TreeMap<>(neu);
        voll.values().removeIf(String::isEmpty);
        liste.add(new Aenderung(Art.NEU, t.name, e.getKey(), wer, Map.of(),
            voll));
        continue;
      }
      Map<String, String> a = new TreeMap<>();
      Map<String, String> n = new TreeMap<>();
      for (String spalte : neu.keySet())
      {
        if (!ohneSpalten.contains(spalte)
            && !Objects.equals(alt.get(spalte), neu.get(spalte)))
        {
          a.put(spalte, alt.get(spalte));
          n.put(spalte, neu.get(spalte));
        }
      }
      if (!NEBENSACHE.containsAll(n.keySet()))
      {
        liste.add(
            new Aenderung(Art.GEAENDERT, t.name, e.getKey(), wer, a, n));
      }
    }
    for (Map.Entry<String, Map<String, String>> e : vorher.entrySet())
    {
      if (!nachher.containsKey(e.getKey()) && !ohneZeilen.contains(e.getKey()))
      {
        liste.add(new Aenderung(Art.GELOESCHT, t.name, e.getKey(),
            person(personen.get(e.getValue().get("MITGLIED"))), e.getValue(),
            Map.of()));
      }
    }
  }

  private void pruefeStammdaten(Connection basis, Connection jetzt)
      throws SQLException
  {
    for (Map.Entry<String, String> s : STAMMDATEN.entrySet())
    {
      Set<String> alt = ids(basis, s.getKey());
      List<Aenderung> betroffen = liste.stream()
          .filter(a -> !a.neu.getOrDefault(s.getKey(), "").isEmpty()
              && !alt.contains(a.neu.get(s.getKey())))
          .toList();
      if (!betroffen.isEmpty())
      {
        throw new SQLException("Auf diesem Rechner wurden " + s.getValue()
            + " neu angelegt und schon benutzt, zum Beispiel bei "
            + betroffen.get(0).person + ". " + s.getValue()
            + " kann nur der Kassierer im Hauptbestand anlegen. Bitte den "
            + "Kassierer darum bitten und die Verwendung hier entfernen.");
      }
    }
  }

  /** Alles außer den übertragenen Tabellen wird nur gemeldet. */
  private void pruefeUebriges(Connection basis, Connection jetzt)
      throws SQLException
  {
    Set<String> bekannt = ANHANG.stream().map(Tabelle::name)
        .collect(Collectors.toSet());
    List<String> anders = new ArrayList<>();
    for (String name : tabellen(jetzt))
    {
      if (!bekannt.contains(name) && !name.equals("MITGLIED")
          && !name.equals("VERSION") && !name.startsWith("EINSTELLUNG")
          && !lies(basis, new Tabelle(name, name, List.of("ID")))
              .equals(lies(jetzt, new Tabelle(name, name, List.of("ID")))))
      {
        anders.add(name.charAt(0) + name.substring(1).toLowerCase());
      }
    }
    if (!anders.isEmpty())
    {
      hinweise.add("Beim GF geändert, wird aber nicht übertragen: "
          + String.join(", ", anders));
    }
  }

  // -------------------------------------------------------------- Übertragen

  /** Ergebnis der Übertragung. */
  static final class Ergebnis
  {
    int uebernommen;

    final List<String> hinweise = new ArrayList<>();

    /** Neue id im Hauptbestand je "TABELLE:id beim GF". */
    final Map<String, String> ids = new TreeMap<>();

    /** Höchste id beim GF je Tabelle, damit Ersatz-ids keine davon belegen. */
    private final Map<String, Long> hoechste = new TreeMap<>();
  }

  /**
   * Trägt die Änderungen in den Hauptbestand ein, ganz oder gar nicht.
   *
   * @param vorige
   *          schon übernommene Änderungen aus derselben Kopie
   * @param ids
   *          Zuordnung aus der vorigen Übernahme
   */
  Ergebnis uebertrage(Connection conn, Aenderungen vorige,
      Map<String, String> ids) throws SQLException
  {
    Ergebnis erg = new Ergebnis();
    erg.ids.putAll(ids);
    Map<String, Aenderung> frueher = vorige.liste.stream()
        .collect(Collectors.toMap(a -> a.tabelle + ":" + a.schluessel, a -> a));
    liste.stream().filter(a -> a.schluessel.matches("\\d+"))
        .forEach(a -> erg.hoechste.merge(a.tabelle,
            Long.valueOf(a.schluessel), Math::max));
    boolean auto = conn.getAutoCommit();
    conn.setAutoCommit(false);
    try
    {
      // Erst alle neuen Mitglieder, damit Verweise auf sie möglich sind
      List<Aenderung> verweise = new ArrayList<>();
      for (Aenderung a : liste)
      {
        if (a.tabelle.equals("MITGLIED") && a.art == Art.NEU)
        {
          uebertrageMitgliedOhneVerweise(conn, a, frueher, erg, verweise);
        }
      }
      for (Aenderung a : verweise)
      {
        uebertrage(conn, MITGLIED, a, frueher, erg);
      }
      for (Aenderung a : liste)
      {
        if (a.tabelle.equals("MITGLIED") && a.art != Art.NEU)
        {
          uebertrage(conn, MITGLIED, a, frueher, erg);
        }
      }
      for (Aenderung a : liste)
      {
        if (!a.tabelle.equals("MITGLIED"))
        {
          Tabelle t = ANHANG.stream().filter(x -> x.name.equals(a.tabelle))
              .findFirst().orElseThrow(() -> new SQLException(
                  "Unbekannter Inhalt in der Datei: " + a.tabelle));
          uebertrage(conn, t, a, frueher, erg);
        }
      }
      Set<String> jetzt = liste.stream()
          .map(a -> a.tabelle + ":" + a.schluessel).collect(Collectors.toSet());
      frueher.forEach((k, a) -> {
        if (!jetzt.contains(k))
        {
          erg.hinweise.add("Vom GF wieder zurückgenommen, bitte prüfen: "
              + a.person + ", " + text(a.tabelle));
        }
      });
      conn.commit();
    }
    catch (SQLException | RuntimeException e)
    {
      conn.rollback();
      throw e;
    }
    finally
    {
      conn.setAutoCommit(auto);
    }
    stelleZaehler(conn);
    return erg;
  }

  private static void uebertrageMitgliedOhneVerweise(Connection conn,
      Aenderung a, Map<String, Aenderung> frueher, Ergebnis erg,
      List<Aenderung> verweise) throws SQLException
  {
    Map<String, String> ohne = new TreeMap<>(a.neu);
    Map<String, String> nur = new TreeMap<>(a.neu);
    ohne.keySet().removeAll(VERWEISE);
    nur.keySet().retainAll(VERWEISE);
    uebertrage(conn, MITGLIED, new Aenderung(Art.NEU, a.tabelle, a.schluessel,
        a.person, Map.of(), ohne), frueher, erg);
    if (!nur.isEmpty())
    {
      Map<String, String> leer = new TreeMap<>();
      nur.keySet().forEach(k -> leer.put(k, ""));
      verweise.add(new Aenderung(Art.GEAENDERT, a.tabelle, a.schluessel,
          a.person, leer, nur));
    }
  }

  private static void uebertrage(Connection conn, Tabelle t, Aenderung a,
      Map<String, Aenderung> frueher, Ergebnis erg) throws SQLException
  {
    String gfId = t.ueberId() ? a.schluessel : null;
    String bekannt = gfId == null ? null
        : erg.ids.get(t.name + ":" + gfId);
    Map<String, String> neu = uebersetze(a.neu, erg.ids);
    if (bekannt != null)
    {
      mandatZuId(neu, gfId, bekannt);
    }
    Map<String, String> where = new LinkedHashMap<>();
    if (t.ueberId())
    {
      where.put("ID", bekannt == null ? gfId : bekannt);
    }
    else
    {
      String[] teile = a.schluessel.split("/");
      for (int i = 0; i < teile.length; i++)
      {
        String spalte = t.schluessel.get(i);
        where.put(spalte, uebersetze(Map.of(spalte, teile[i]), erg.ids)
            .get(spalte));
      }
    }
    Map<String, String> ist = zeile(conn, t, where);

    if (a.art == Art.NEU && t.ueberId() && bekannt == null)
    {
      if (ist != null) // id inzwischen im Hauptbestand vergeben
      {
        String id = String.valueOf(Math.max(naechsteId(conn, t),
            erg.hoechste.get(t.name) + 1));
        if (mandatZuId(neu, gfId, id))
        {
          erg.hinweise.add("Neue Mandatsreferenz " + neu.get("MANDATID")
              + " statt " + a.neu.get("MANDATID") + ": " + a.person);
        }
        neu.put("ID", id);
      }
      erg.ids.put(t.name + ":" + gfId, neu.get("ID"));
      einfuegen(conn, t, neu);
      erg.uebernommen++;
      return;
    }
    if (a.art == Art.GELOESCHT)
    {
      if (ist != null)
      {
        loesche(conn, t, where);
        erg.uebernommen++;
      }
      return;
    }
    if (ist == null)
    {
      if (a.art == Art.NEU && !t.ueberId())
      {
        neu.remove("ID"); // vergibt die Datenbank
        einfuegen(conn, t, neu);
        erg.uebernommen++;
      }
      else
      {
        erg.hinweise.add("Im Hauptbestand nicht mehr vorhanden, nicht "
            + "übernommen: " + a.person + ", " + t.text);
      }
      return;
    }

    Aenderung davor = frueher.get(t.name + ":" + a.schluessel);
    Map<String, String> alt = uebersetze(a.alt, erg.ids);
    Map<String, String> schon = davor == null ? Map.of()
        : uebersetze(davor.neu, erg.ids);
    Map<String, String> setzen = new LinkedHashMap<>();
    for (Map.Entry<String, String> e : neu.entrySet())
    {
      String spalte = e.getKey();
      String hier = ist.getOrDefault(spalte, "");
      if (spalte.equals("ID") || hier.equals(e.getValue()))
      {
        continue;
      }
      if (hier.equals(alt.getOrDefault(spalte, ""))
          || hier.equals(schon.get(spalte)) || NEBENSACHE.contains(spalte))
      {
        setzen.put(spalte, e.getValue());
      }
      else
      {
        erg.hinweise.add("Auf beiden Rechnern geändert, der Wert im "
            + "Hauptbestand bleibt: " + a.person + ", " + feld(spalte) + " ist "
            + zeige(hier) + ", beim GF " + zeige(e.getValue()));
      }
    }
    if (!NEBENSACHE.containsAll(setzen.keySet()))
    {
      aendere(conn, t, setzen, where);
      erg.uebernommen++;
    }
  }

  /** Die Mandatsreferenz beginnt üblicherweise mit der id des Mitglieds. */
  private static boolean mandatZuId(Map<String, String> werte, String alt,
      String neu)
  {
    String mandat = werte.getOrDefault("MANDATID", "");
    if (!mandat.startsWith(alt + "-"))
    {
      return false;
    }
    werte.put("MANDATID", neu + mandat.substring(alt.length()));
    return true;
  }

  /** Übersetzt Mitglieds-ids des GF in ids des Hauptbestands. */
  private static Map<String, String> uebersetze(Map<String, String> werte,
      Map<String, String> ids)
  {
    Map<String, String> erg = new TreeMap<>(werte);
    erg.replaceAll((spalte, wert) -> VERWEISE.contains(spalte)
        ? ids.getOrDefault("MITGLIED:" + wert, wert)
        : wert);
    return erg;
  }

  // ------------------------------------------------------------- Datenbank

  private static Set<String> tabellen(Connection conn) throws SQLException
  {
    Set<String> namen = new java.util.TreeSet<>();
    try (ResultSet rs = conn.getMetaData().getTables(null, "PUBLIC", "%",
        new String[] { "TABLE", "BASE TABLE" }))
    {
      while (rs.next())
      {
        namen.add(rs.getString("TABLE_NAME"));
      }
    }
    return namen;
  }

  private static Set<String> ids(Connection conn, String tabelle)
      throws SQLException
  {
    return lies(conn, new Tabelle(tabelle, tabelle, List.of("ID"))).keySet();
  }

  private static Map<String, Map<String, String>> lies(Connection conn,
      Tabelle t) throws SQLException
  {
    Map<String, Map<String, String>> erg = new LinkedHashMap<>();
    try (Statement st = conn.createStatement();
        ResultSet rs = st
            .executeQuery("SELECT * FROM " + t.name + " ORDER BY id"))
    {
      while (rs.next())
      {
        Map<String, String> z = werte(rs);
        String key = t.schluessel.stream().map(z::get)
            .collect(Collectors.joining("/"));
        if (!t.ueberId())
        {
          z.remove("ID");
        }
        // Die Mitgliedermaske speichert auch leere Zusatzfelder
        if (!t.name.equals("ZUSATZFELDER") || !istLeer(t, z))
        {
          erg.put(key, z);
        }
      }
    }
    return erg;
  }

  private static boolean istLeer(Tabelle t, Map<String, String> z)
  {
    return z.entrySet().stream()
        .allMatch(e -> t.schluessel.contains(e.getKey())
            || e.getValue().isEmpty() || e.getValue().equals("FALSE"));
  }

  private static Map<String, String> werte(ResultSet rs) throws SQLException
  {
    ResultSetMetaData md = rs.getMetaData();
    Map<String, String> z = new TreeMap<>();
    for (int i = 1; i <= md.getColumnCount(); i++)
    {
      String wert = rs.getString(i);
      z.put(md.getColumnName(i), wert == null ? "" : wert);
    }
    return z;
  }

  private static Map<String, String> zeile(Connection conn, Tabelle t,
      Map<String, String> where) throws SQLException
  {
    try (PreparedStatement ps = conn.prepareStatement(
        "SELECT * FROM " + t.name + bedingung(where)))
    {
      int i = 1;
      for (String wert : where.values())
      {
        ps.setString(i++, wert);
      }
      try (ResultSet rs = ps.executeQuery())
      {
        return rs.next() ? werte(rs) : null;
      }
    }
  }

  private static String bedingung(Map<String, String> where)
  {
    return " WHERE " + where.keySet().stream().map(s -> name(s) + " = ?")
        .collect(Collectors.joining(" AND "));
  }

  /**
   * Spalten, die nicht NULL sein dürfen. Leere Texte stehen dort als "", in
   * allen anderen Spalten als NULL.
   */
  private static Set<String> pflicht(Connection conn, Tabelle t)
      throws SQLException
  {
    Set<String> erg = new java.util.HashSet<>();
    try (Statement st = conn.createStatement();
        ResultSet rs = st
            .executeQuery("SELECT * FROM " + t.name + " WHERE 1 = 0"))
    {
      ResultSetMetaData md = rs.getMetaData();
      for (int i = 1; i <= md.getColumnCount(); i++)
      {
        if (md.isNullable(i) == ResultSetMetaData.columnNoNulls)
        {
          erg.add(md.getColumnName(i));
        }
      }
    }
    erg.remove("ID");
    return erg;
  }

  /** Spaltennamen kommen aus der Datei, daher nur einfache Namen zulassen. */
  private static String name(String spalte)
  {
    if (!spalte.matches("[A-Z][A-Z0-9_]*"))
    {
      throw new IllegalArgumentException("Ungültiges Feld in der Datei");
    }
    return spalte;
  }

  private static void aendere(Connection conn, Tabelle t,
      Map<String, String> setzen, Map<String, String> where)
      throws SQLException
  {
    Set<String> pflicht = pflicht(conn, t);
    try (PreparedStatement ps = conn.prepareStatement("UPDATE " + t.name
        + " SET "
        + setzen.keySet().stream().map(s -> name(s) + " = ?")
            .collect(Collectors.joining(", "))
        + bedingung(where)))
    {
      int i = 1;
      for (Map.Entry<String, String> e : setzen.entrySet())
      {
        ps.setString(i++, e.getValue().isEmpty()
            && !pflicht.contains(e.getKey()) ? null : e.getValue());
      }
      for (String wert : where.values())
      {
        ps.setString(i++, wert);
      }
      ps.executeUpdate();
    }
  }

  private static void loesche(Connection conn, Tabelle t,
      Map<String, String> where) throws SQLException
  {
    try (PreparedStatement ps = conn
        .prepareStatement("DELETE FROM " + t.name + bedingung(where)))
    {
      int i = 1;
      for (String wert : where.values())
      {
        ps.setString(i++, wert);
      }
      ps.executeUpdate();
    }
  }

  private static void einfuegen(Connection conn, Tabelle t,
      Map<String, String> gefuellt) throws SQLException
  {
    Map<String, String> werte = new TreeMap<>(gefuellt);
    pflicht(conn, t).forEach(spalte -> werte.putIfAbsent(spalte, ""));
    try (PreparedStatement ps = conn.prepareStatement("INSERT INTO " + t.name
        + " (" + werte.keySet().stream().map(Aenderungen::name)
            .collect(Collectors.joining(", "))
        + ") VALUES ("
        + werte.keySet().stream().map(s -> "?")
            .collect(Collectors.joining(", "))
        + ")"))
    {
      int i = 1;
      for (String wert : werte.values())
      {
        ps.setString(i++, wert);
      }
      ps.executeUpdate();
    }
  }

  private static long naechsteId(Connection conn, Tabelle t)
      throws SQLException
  {
    try (Statement st = conn.createStatement();
        ResultSet rs = st
            .executeQuery("SELECT COALESCE(MAX(id), 0) + 1 FROM " + t.name))
    {
      rs.next();
      return rs.getLong(1);
    }
  }

  /** Nach dem Eintragen fester ids die automatische Zählung nachziehen. */
  private static void stelleZaehler(Connection conn) throws SQLException
  {
    List<Tabelle> alle = new ArrayList<>(ANHANG);
    alle.add(MITGLIED);
    for (Tabelle t : alle)
    {
      if (t.ueberId())
      {
        try (Statement st = conn.createStatement())
        {
          st.execute("ALTER TABLE " + t.name + " ALTER COLUMN id RESTART WITH "
              + naechsteId(conn, t));
        }
      }
    }
  }

  // --------------------------------------------------------------- Anzeige

  private static String person(Map<String, String> mitglied)
  {
    if (mitglied == null)
    {
      return "unbekanntes Mitglied";
    }
    String vorname = mitglied.getOrDefault("VORNAME", "");
    return mitglied.getOrDefault("NAME", "")
        + (vorname.isEmpty() ? "" : ", " + vorname);
  }

  private static String text(String tabelle)
  {
    return ANHANG.stream().filter(t -> t.name.equals(tabelle))
        .map(Tabelle::text).findFirst().orElse(MITGLIED.text);
  }

  private static final Map<String, String> FELDER = Map.ofEntries(
      Map.entry("STRASSE", "Straße"), Map.entry("PLZ", "PLZ"),
      Map.entry("IBAN", "IBAN"), Map.entry("BIC", "BIC"),
      Map.entry("EMAIL", "E-Mail"),
      Map.entry("TELEFONPRIVAT", "Telefon privat"),
      Map.entry("TELEFONDIENSTLICH", "Telefon dienstlich"),
      Map.entry("KUENDIGUNG", "Kündigung"),
      Map.entry("ZAHLUNGSRHYTMUS", "Zahlungsrhythmus"),
      Map.entry("MANDATDATUM", "Mandatsdatum"),
      Map.entry("MANDATID", "Mandatsreferenz"),
      Map.entry("ZAHLERID", "Familienzahler"),
      Map.entry("ALTZAHLER", "Abweichender Zahler"),
      Map.entry("LETZTEAENDERUNG", "Letzte Änderung"),
      Map.entry("EXTERNEMITGLIEDSNUMMER", "Externe Mitgliedsnummer"));

  private static String feld(String spalte)
  {
    if (spalte.startsWith("FELD") && !spalte.equals("FELDDEFINITION"))
    {
      return "Inhalt";
    }
    return FELDER.getOrDefault(spalte,
        spalte.charAt(0) + spalte.substring(1).toLowerCase());
  }

  private static String zeige(String wert)
  {
    if (wert == null || wert.isEmpty())
    {
      return "leer";
    }
    if (wert.matches("\\d{4}-\\d\\d-\\d\\d"))
    {
      return wert.substring(8) + "." + wert.substring(5, 7) + "."
          + wert.substring(0, 4);
    }
    return switch (wert)
    {
      case "TRUE" -> "Ja";
      case "FALSE" -> "Nein";
      default -> wert;
    };
  }

  /** Lesbare Zeilen für die Vorschau. */
  List<String> beschreibe(Connection conn) throws SQLException
  {
    List<String> zeilen = new ArrayList<>();
    for (Aenderung a : liste)
    {
      String was = switch (a.art)
      {
        case NEU -> a.tabelle.equals("MITGLIED") ? "Neues Mitglied" : "neu";
        case GEAENDERT -> "geändert";
        case GELOESCHT -> "entfernt";
      };
      if (a.tabelle.equals("MITGLIED") && a.art == Art.NEU)
      {
        zeilen.add(was + ": " + a.person);
        continue;
      }
      Map<String, String> werte = a.art == Art.GELOESCHT ? a.alt : a.neu;
      String[] schluessel = a.schluessel.split("/");
      String name = switch (a.tabelle)
      {
        case "ZUSATZFELDER" -> nachschlagen(conn, "FELDDEFINITION", "LABEL",
            schluessel[1]);
        case "EIGENSCHAFTEN" -> "Eigenschaft "
            + nachschlagen(conn, "EIGENSCHAFT", "BEZEICHNUNG", schluessel[1]);
        case "SEKUNDAEREBEITRAGSGRUPPE" -> "Weitere Beitragsgruppe "
            + nachschlagen(conn, "BEITRAGSGRUPPE", "BEZEICHNUNG",
                schluessel[1]);
        case "MITGLIED" -> "";
        default -> text(a.tabelle);
      };
      List<String> teile = new ArrayList<>();
      for (String spalte : werte.keySet())
      {
        if (Set.of("ID", "MITGLIED", "FELDDEFINITION", "EIGENSCHAFT")
            .contains(spalte) || NEBENSACHE.contains(spalte)
            || a.tabelle.equals("SEKUNDAEREBEITRAGSGRUPPE")
            || (a.art != Art.GEAENDERT && (werte.get(spalte).isEmpty()
                || (a.tabelle.equals("ZUSATZFELDER")
                    && werte.get(spalte).equals("FALSE")))))
        {
          continue;
        }
        String wert = a.art == Art.GEAENDERT
            ? zeige(anzeigewert(conn, spalte, a.alt.get(spalte))) + " → "
                + zeige(anzeigewert(conn, spalte, a.neu.get(spalte)))
            : zeige(anzeigewert(conn, spalte, werte.get(spalte)));
        teile.add(a.tabelle.equals("ZUSATZFELDER") ? wert
            : feld(spalte) + " " + wert);
      }
      zeilen.add(a.person + ": " + (name.isEmpty() ? "" : name + " ")
          + (a.art == Art.GEAENDERT && !teile.isEmpty() ? "" : was + " ")
          + String.join(", ", teile));
    }
    return zeilen;
  }

  private static String anzeigewert(Connection conn, String spalte,
      String wert) throws SQLException
  {
    return switch (spalte)
    {
      case "BEITRAGSGRUPPE", "LEHRGANGSART" -> nachschlagen(conn, spalte,
          "BEZEICHNUNG", wert);
      default -> wert;
    };
  }

  private static String nachschlagen(Connection conn, String tabelle,
      String spalte, String id) throws SQLException
  {
    if (id == null || id.isEmpty())
    {
      return "";
    }
    try (PreparedStatement ps = conn.prepareStatement(
        "SELECT " + spalte + " FROM " + tabelle + " WHERE id = ?"))
    {
      ps.setString(1, id);
      try (ResultSet rs = ps.executeQuery())
      {
        return rs.next() ? rs.getString(1) : id;
      }
    }
  }

  // ------------------------------------------------------------- Textformat

  /** Eine Zeile je Wert, Felder durch Tab getrennt. */
  String alsText()
  {
    StringBuilder s = new StringBuilder();
    for (Aenderung a : liste)
    {
      zeile(s, "E", a.art.name(), a.tabelle, a.schluessel, a.person);
      a.alt.forEach((k, v) -> zeile(s, "A", k, v));
      a.neu.forEach((k, v) -> zeile(s, "N", k, v));
    }
    hinweise.forEach(h -> zeile(s, "H", h));
    return s.toString();
  }

  static Aenderungen ausText(String text)
  {
    Aenderungen erg = new Aenderungen();
    Aenderung a = null;
    for (String z : text.split("\n"))
    {
      if (z.isEmpty())
      {
        continue;
      }
      String[] f = z.split("\t", -1);
      for (int i = 0; i < f.length; i++)
      {
        f[i] = entschaerfe(f[i]);
      }
      switch (f[0])
      {
        case "E" ->
        {
          a = new Aenderung(Art.valueOf(f[1]), f[2], f[3], f[4],
              new TreeMap<>(), new TreeMap<>());
          erg.liste.add(a);
        }
        case "A" -> a.alt.put(f[1], f[2]);
        case "N" -> a.neu.put(f[1], f[2]);
        case "H" -> erg.hinweise.add(f[1]);
        default -> throw new IllegalArgumentException(
            "Unbekannter Inhalt in der Datei");
      }
    }
    return erg;
  }

  private static void zeile(StringBuilder s, String... felder)
  {
    for (int i = 0; i < felder.length; i++)
    {
      s.append(i == 0 ? "" : "\t")
          .append(felder[i].replace("\\", "\\\\").replace("\t", "\\t")
              .replace("\n", "\\n").replace("\r", "\\r"));
    }
    s.append('\n');
  }

  private static String entschaerfe(String s)
  {
    StringBuilder erg = new StringBuilder();
    for (int i = 0; i < s.length(); i++)
    {
      char c = s.charAt(i);
      if (c != '\\' || i + 1 == s.length())
      {
        erg.append(c);
        continue;
      }
      c = s.charAt(++i);
      erg.append(c == 't' ? '\t' : c == 'n' ? '\n' : c == 'r' ? '\r' : c);
    }
    return erg.toString();
  }
}
