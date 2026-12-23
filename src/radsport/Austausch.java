package radsport;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.SQLException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;

import de.willuhn.jameica.security.Wallet;
import de.willuhn.jameica.system.Application;
import de.willuhn.util.ApplicationException;

/**
 * Datenaustausch ohne Server. Der Kassierer führt den Hauptbestand. Der GF
 * arbeitet mit einer Kopie und schickt nur seine Änderungen zurück.
 */
final class Austausch
{
  static final String ENDUNG = ".radsport";

  private static final int SICHERUNGEN = 5;

  private static final String ID = "id";

  private static final String VERSION = "version";

  private static final String DATUM = "datum";

  /** Beim Kassierer schon übernommene Änderungsdateien. */
  private static final String EINGETROFFEN = "eingetroffen";

  private static final String IDS = "ids";

  /** Lokale Dateien mit dem Stand des Austauschs. */
  private static final List<String> ZUSTAND = List.of("basis", "verschickt",
      "uebernommen");

  private final Connection conn;

  private final Path ordner;

  private final Wallet wallet;

  Austausch() throws Exception
  {
    this(Datenbank.verbindung(),
        Path.of(Application.getPluginLoader().getPlugin(Plugin.class)
            .getResources().getWorkPath()),
        new Wallet(Plugin.class));
  }

  Austausch(Connection conn, Path ordner, Wallet wallet) throws IOException
  {
    this.conn = conn;
    this.ordner = Files.createDirectories(ordner);
    this.wallet = wallet;
  }

  // -------------------------------------------------------------- Passwort

  /** Gemeinsames Passwort beider Rechner oder null. */
  String getPasswort()
  {
    return (String) wallet.get("austausch");
  }

  void setPasswort(String passwort) throws Exception
  {
    wallet.set("austausch", Tresor.normalisiere(passwort));
  }

  /** Wie getPasswort(), aber mit verständlichem Fehler, wenn es fehlt. */
  String passwort() throws ApplicationException
  {
    String p = getPasswort();
    if (p == null)
    {
      throw new ApplicationException(
          "Bitte zuerst das Passwort für den Austausch festlegen.");
    }
    return p;
  }

  /** Eigenes Passwort dieses Rechners für die hier abgelegten Dateien. */
  private String lokal() throws Exception
  {
    String p = (String) wallet.get("lokal");
    if (p == null)
    {
      p = Tresor.neuesPasswort();
      wallet.set("lokal", p);
    }
    return p;
  }

  // ------------------------------------------------------------- Kassierer

  /** Schreibt den ganzen Bestand für den anderen Rechner. */
  void erstelleKopie(File ziel) throws Exception
  {
    Paket p = neu(Paket.KOPIE)
        .set(EINGETROFFEN, String.join("\n", eingetroffen()))
        .set(Paket.INHALT, Datenbank.abzug(conn));
    byte[] datei = p.speichere(passwort());
    schreibe(ziel.toPath(), datei);
    // Hier entsteht die Kopie, also ist hier der Hauptbestand
    schreibe(ordner.resolve("hauptbestand"), new byte[0]);
  }

  boolean istHauptbestand()
  {
    return Files.exists(ordner.resolve("hauptbestand"));
  }

  /** Geprüfte Änderungsdatei samt lesbarer Vorschau. */
  record Eingang(Paket paket, Aenderungen aenderungen, List<String> vorschau)
  {
  }

  Eingang oeffneAenderungen(File quelle) throws Exception
  {
    Paket p = oeffne(quelle, Paket.AENDERUNGEN);
    if (eingetroffen().contains(p.get(ID)))
    {
      throw new ApplicationException(
          "Diese Datei wurde schon übernommen (Stand " + p.get(DATUM) + ").");
    }
    Paket davor = ladeLokal("uebernommen");
    if (davor != null && davor.get(Paket.KOPIE).equals(p.get(Paket.KOPIE))
        && Long.parseLong(davor.get("zeit")) > Long.parseLong(p.get("zeit")))
    {
      throw new ApplicationException("Es wurde schon eine neuere Datei vom "
          + "GF übernommen (Stand " + davor.get(DATUM) + ").");
    }
    Aenderungen a = Aenderungen.ausText(p.get(Paket.INHALT));
    List<String> vorschau = new ArrayList<>(a.beschreibe(conn));
    vorschau.addAll(a.hinweise);
    return new Eingang(p, a, vorschau);
  }

  /** Trägt die Änderungen ein und liefert die Zahl und die Hinweise. */
  Aenderungen.Ergebnis uebernehme(Eingang eingang) throws Exception
  {
    Paket p = eingang.paket;
    Paket davor = ladeLokal("uebernommen");
    Aenderungen vorige = new Aenderungen();
    Map<String, String> ids = new TreeMap<>();
    if (davor != null && davor.get(Paket.KOPIE).equals(p.get(Paket.KOPIE)))
    {
      vorige = Aenderungen.ausText(davor.get(Paket.INHALT));
      davor.get(IDS).lines().map(z -> z.split("="))
          .forEach(z -> ids.put(z[0], z[1]));
    }
    sichere();
    Aenderungen.Ergebnis erg = eingang.aenderungen.uebertrage(conn, vorige,
        ids);
    StringBuilder zuordnung = new StringBuilder();
    erg.ids.forEach(
        (k, v) -> zuordnung.append(k).append('=').append(v).append('\n'));
    Set<String> ein = eingetroffen();
    ein.add(p.get(ID));
    speichereLokal("uebernommen", p.set(IDS, zuordnung.toString())
        .set(EINGETROFFEN, String.join("\n", ein)));
    return erg;
  }

  private Set<String> eingetroffen() throws Exception
  {
    Paket p = ladeLokal("uebernommen");
    return new LinkedHashSet<>(p == null ? List.of()
        : p.get(EINGETROFFEN).lines().toList());
  }

  // -------------------------------------------------------------------- GF

  /** Stand der Kopie, mit der hier gearbeitet wird, oder null. */
  String standDerKopie() throws Exception
  {
    Paket basis = ladeLokal("basis");
    return basis == null ? null : basis.get(DATUM);
  }

  /** Was seit der Übernahme der Kopie geändert wurde. */
  Aenderungen eigeneAenderungen() throws Exception
  {
    return eigeneAenderungen(basis());
  }

  private Aenderungen eigeneAenderungen(Paket basis) throws Exception
  {
    pruefeVersion(basis);
    try (Connection vorher = Datenbank.imSpeicher(conn,
        basis.get(Paket.INHALT)))
    {
      return Aenderungen.vergleiche(vorher, conn);
    }
    catch (SQLException e)
    {
      throw new ApplicationException(e.getMessage(), e);
    }
  }

  private Paket basis() throws Exception
  {
    Paket basis = ladeLokal("basis");
    if (basis == null)
    {
      throw new ApplicationException("Auf diesem Rechner wurde noch keine "
          + "Kopie übernommen. Bitte zuerst eine Kopie vom Kassierer "
          + "einlesen.");
    }
    return basis;
  }

  List<String> beschreibe(Aenderungen a) throws SQLException
  {
    List<String> zeilen = new ArrayList<>(a.beschreibe(conn));
    zeilen.addAll(a.hinweise);
    return zeilen;
  }

  void schreibeAenderungen(File ziel) throws Exception
  {
    Paket basis = basis();
    Aenderungen a = eigeneAenderungen(basis);
    if (a.liste.isEmpty() && a.hinweise.isEmpty())
    {
      throw new ApplicationException("Seit der Kopie vom " + basis.get(DATUM)
          + " wurde nichts geändert.");
    }
    Paket p = neu(Paket.AENDERUNGEN).set(Paket.KOPIE, basis.get(ID))
        .set(Paket.INHALT, a.alsText());
    schreibe(ziel.toPath(), p.speichere(passwort()));
    speichereLokal("verschickt", p);
  }

  String stand(Paket p)
  {
    return p.get(DATUM);
  }

  /** Eine geprüfte Kopie. Bei offen gehen Änderungen verloren. */
  record Kopie(Paket paket, Aenderungen offen)
  {
  }

  Kopie oeffneKopie(File quelle) throws Exception
  {
    Paket p = oeffne(quelle, Paket.KOPIE);
    // Vorab prüfen, ob sich der Inhalt vollständig laden lässt
    Datenbank.imSpeicher(conn, p.get(Paket.INHALT)).close();
    Aenderungen offen = null;
    Paket basis = ladeLokal("basis");
    if (basis != null)
    {
      Aenderungen a = eigeneAenderungen(basis);
      Paket verschickt = ladeLokal("verschickt");
      boolean angekommen = verschickt != null
          && verschickt.get(Paket.INHALT).equals(a.alsText())
          && p.get(EINGETROFFEN).lines().toList()
              .contains(verschickt.get(ID));
      if (!angekommen && !(a.liste.isEmpty() && a.hinweise.isEmpty()))
      {
        offen = a;
      }
    }
    return new Kopie(p, offen);
  }

  /** Ersetzt den Bestand dieses Rechners. Danach Programm neu starten. */
  void uebernehme(Kopie kopie) throws Exception
  {
    ersetze(kopie.paket.get(Paket.INHALT));
    speichereLokal("basis", kopie.paket);
    Files.deleteIfExists(datei("verschickt"));
  }

  // --------------------------------------------------------------- Dateien

  private Paket neu(String typ) throws SQLException
  {
    Date jetzt = new Date();
    return new Paket().set(Paket.TYP, typ).set(ID, UUID.randomUUID().toString())
        .set(VERSION, Datenbank.version(conn))
        .set("zeit", String.valueOf(jetzt.getTime()))
        .set(DATUM, new SimpleDateFormat("dd.MM.yyyy HH:mm").format(jetzt));
  }

  private Paket oeffne(File quelle, String typ) throws Exception
  {
    Paket p = Paket.lade(Files.readAllBytes(quelle.toPath()), passwort());
    if (!p.get(Paket.TYP).equals(typ))
    {
      throw new ApplicationException(typ.equals(Paket.KOPIE)
          ? "Das ist eine Datei mit Änderungen, keine Kopie des Bestands."
          : "Das ist eine Kopie des Bestands, keine Datei mit Änderungen.");
    }
    pruefeVersion(p);
    return p;
  }

  private void pruefeVersion(Paket p) throws SQLException, ApplicationException
  {
    if (!p.get(VERSION).equals(Datenbank.version(conn)))
    {
      throw new ApplicationException("Auf den beiden Rechnern laufen "
          + "verschiedene Versionen von OpenJVerein. Bitte auf beiden "
          + "dieselbe Version installieren. Nach einem Update muss der "
          + "Kassierer eine neue Kopie erstellen.");
    }
  }

  /**
   * Verschlüsselte Sicherung des Bestands und des Austauschstands, die letzten
   * fünf bleiben.
   */
  private String sichere() throws Exception
  {
    String abzug = Datenbank.abzug(conn);
    Paket p = neu(Paket.KOPIE).set(Paket.INHALT, abzug);
    for (String name : ZUSTAND)
    {
      if (Files.exists(datei(name)))
      {
        p.set(name, Base64.getEncoder()
            .encodeToString(Files.readAllBytes(datei(name))));
      }
    }
    speichereLokal(
        "sicherung-" + new SimpleDateFormat("yyyyMMdd-HHmmss-SSS")
            .format(new Date()),
        p);
    for (Path d : sicherungen().stream().skip(SICHERUNGEN).toList())
    {
      Files.delete(d);
    }
    return abzug;
  }

  /** Neueste zuerst. */
  private List<Path> sicherungen() throws IOException
  {
    try (Stream<Path> alle = Files.list(ordner))
    {
      return alle
          .filter(d -> d.getFileName().toString().startsWith("sicherung-"))
          .sorted(Comparator.reverseOrder()).toList();
    }
  }

  /** Letzte Sicherung oder null. */
  Paket letzteSicherung() throws Exception
  {
    List<Path> alle = sicherungen();
    return alle.isEmpty() ? null
        : Paket.lade(Files.readAllBytes(alle.get(0)), lokal());
  }

  /**
   * Holt den Stand der Sicherung zurück. Der jetzige Stand wird vorher selbst
   * gesichert, der Schritt lässt sich also ebenso zurücknehmen.
   */
  void stelleWiederHer(Paket sicherung) throws Exception
  {
    pruefeVersion(sicherung);
    Datenbank.imSpeicher(conn, sicherung.get(Paket.INHALT)).close();
    ersetze(sicherung.get(Paket.INHALT));
    for (String name : ZUSTAND)
    {
      if (sicherung.get(name).isEmpty())
      {
        Files.deleteIfExists(datei(name));
      }
      else
      {
        schreibe(datei(name), Base64.getDecoder().decode(sicherung.get(name)));
      }
    }
  }

  private void ersetze(String abzug) throws Exception
  {
    String vorher = sichere();
    try
    {
      Datenbank.ersetze(conn, abzug);
    }
    catch (SQLException e)
    {
      Datenbank.ersetze(conn, vorher);
      throw new ApplicationException("Die Daten ließen sich nicht einspielen. "
          + "Der bisherige Bestand ist wiederhergestellt.", e);
    }
  }

  private Path datei(String name)
  {
    return ordner.resolve(name + ENDUNG);
  }

  private void speichereLokal(String name, Paket p) throws Exception
  {
    schreibe(datei(name), p.speichere(lokal()));
  }

  private Paket ladeLokal(String name) throws Exception
  {
    try
    {
      return Paket.lade(Files.readAllBytes(datei(name)), lokal());
    }
    catch (NoSuchFileException e)
    {
      return null;
    }
  }

  /** Erst vollständig schreiben, dann umbenennen, wegen Cloud-Ordnern. */
  private static void schreibe(Path ziel, byte[] daten) throws IOException
  {
    Path tmp = Files.createTempFile(ziel.toAbsolutePath().getParent(),
        "radsport", ".tmp");
    try
    {
      Files.write(tmp, daten);
      Files.move(tmp, ziel, StandardCopyOption.REPLACE_EXISTING);
    }
    finally
    {
      Files.deleteIfExists(tmp);
    }
  }
}
