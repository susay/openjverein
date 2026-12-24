package de.jost_net.JVerein.io;

/**
 * Eine Zeile der Importdatei ohne ID, zu der es nach Name und Geburtsdatum
 * genau ein Mitglied gibt.
 *
 * @param zeile
 *          Zeilennummer in der Datei
 * @param id
 *          ID des vorhandenen Mitglieds
 * @param mitglied
 *          Name und Geburtsdatum
 */
public record ImportTreffer(int zeile, String id, String mitglied)
{
  // Getter für die Anzeige in Tabellen

  public Integer getZeile()
  {
    return zeile;
  }

  public String getId()
  {
    return id;
  }

  public String getMitglied()
  {
    return mitglied;
  }
}
