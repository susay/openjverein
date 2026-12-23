package radsport;

import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;

import de.jost_net.JVerein.Einstellungen;
import de.willuhn.util.ApplicationException;

/** Zugriff auf die OpenJVerein-Datenbank als Ganzes. */
final class Datenbank
{
  /** Trennt die Befehle im Datenbankabzug, in SQL ein Kommentar. */
  private static final String TRENNER = "\n--//--\n";

  private Datenbank()
  {
  }

  /** Verbindung, die OpenJVerein selbst benutzt. Nicht schließen. */
  static Connection verbindung() throws Exception
  {
    Object service = Einstellungen.getDBService();
    // In OpenJVerein 4.3 ist die Methode noch nicht öffentlich
    for (Class<?> c = service.getClass(); c != null; c = c.getSuperclass())
    {
      try
      {
        Method m = c.getDeclaredMethod("getConnection");
        m.setAccessible(true);
        Connection conn = (Connection) m.invoke(service);
        if (!"H2".equals(conn.getMetaData().getDatabaseProductName()))
        {
          throw new ApplicationException("Der Datenaustausch geht nur mit der "
              + "eingebauten Datenbank (H2) von OpenJVerein.");
        }
        return conn;
      }
      catch (NoSuchMethodException e)
      {
        // in der Oberklasse weitersuchen
      }
    }
    throw new ApplicationException(
        "Diese Version von OpenJVerein wird nicht unterstützt.");
  }

  /** Stand des Datenbankschemas und Programmversion. */
  static String version(Connection conn) throws SQLException
  {
    try (Statement st = conn.createStatement();
        ResultSet rs = st.executeQuery("SELECT version FROM version"))
    {
      return rs.next() ? rs.getString(1) : "";
    }
  }

  static String abzug(Connection conn) throws SQLException
  {
    List<String> befehle = new ArrayList<>();
    try (Statement st = conn.createStatement();
        ResultSet rs = st.executeQuery("SCRIPT NOSETTINGS"))
    {
      while (rs.next())
      {
        String sql = rs.getString(1);
        // Das Passwort des Hauptbenutzers bleibt je Rechner eigen
        if (!sql.startsWith("CREATE USER") || !sql.endsWith(" ADMIN;"))
        {
          befehle.add(sql);
        }
      }
    }
    return String.join(TRENNER, befehle);
  }

  /** Ersetzt den gesamten Inhalt der Datenbank durch den Abzug. */
  static void ersetze(Connection conn, String abzug) throws SQLException
  {
    try (Statement st = conn.createStatement())
    {
      st.execute("DROP ALL OBJECTS");
      for (String sql : abzug.split(TRENNER))
      {
        st.execute(sql);
      }
      st.execute("COMMIT");
    }
  }

  /** Lädt einen Abzug in eine eigene Datenbank im Arbeitsspeicher. */
  static Connection imSpeicher(Connection vorbild, String abzug)
      throws Exception
  {
    String url = vorbild.getMetaData().getURL();
    String art = url.substring(0, url.indexOf(':', "jdbc:".length()) + 1);
    String treiber = art.equals("jdbc:h2v2:") ? "org.h2v2.Driver"
        : "org.h2.Driver";
    Properties zugang = new Properties();
    zugang.setProperty("user", vorbild.getMetaData().getUserName());
    zugang.setProperty("password", UUID.randomUUID().toString());
    Connection conn = ((Driver) Class
        .forName(treiber, true, vorbild.getClass().getClassLoader())
        .getConstructor().newInstance()).connect(art + "mem:radsport" + UUID.randomUUID(), zugang);
    try
    {
      ersetze(conn, abzug);
      return conn;
    }
    catch (SQLException e)
    {
      conn.close();
      throw e;
    }
  }
}
