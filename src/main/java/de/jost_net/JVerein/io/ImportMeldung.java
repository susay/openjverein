package de.jost_net.JVerein.io;

/**
 * Ein Fehler oder Hinweis aus der Prüfung einer Importdatei.
 *
 * @param fehler
 *          true, wenn der Import damit nicht möglich ist
 * @param zeile
 *          Zeilennummer wie in Excel, 0 wenn die ganze Datei betroffen ist
 * @param spalte
 *          Name der Spalte, bei vorhandenen Spalten mit dem Buchstaben aus
 *          Excel, oder leer
 * @param wert
 *          Inhalt der Zelle oder leer
 * @param text
 *          Was ist falsch und wie lässt es sich beheben
 */
public record ImportMeldung(boolean fehler, int zeile, String spalte,
    String wert, String text)
{
  // Getter für die Anzeige in Tabellen

  public String getArt()
  {
    return fehler ? "Fehler" : "Hinweis";
  }

  public Integer getZeile()
  {
    return zeile == 0 ? null : zeile;
  }

  public String getSpalte()
  {
    return spalte;
  }

  public String getWert()
  {
    return wert;
  }

  public String getText()
  {
    return text;
  }

  @Override
  public String toString()
  {
    StringBuilder ort = new StringBuilder();
    if (zeile != 0)
    {
      ort.append("Zeile ").append(zeile);
    }
    if (!spalte.isEmpty())
    {
      ort.append(ort.isEmpty() ? "" : ", ").append("Spalte ").append(spalte);
    }
    if (!wert.isEmpty())
    {
      ort.append(ort.isEmpty() ? "" : ", ").append("Wert \"").append(wert)
          .append("\"");
    }
    return ort.isEmpty() ? text : ort + ": " + text;
  }
}
