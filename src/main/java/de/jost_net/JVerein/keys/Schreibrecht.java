/**********************************************************************
 * This program is free software: you can redistribute it and/or modify it under the terms of the 
 * GNU General Public License as published by the Free Software Foundation, either version 3 of the 
 * License, or (at your option) any later version.
 *
 *  This program is distributed in the hope that it will be useful,  but WITHOUT ANY WARRANTY; without 
 *  even the implied warranty of  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See 
 *  the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with this program.  If not, 
 * see <http://www.gnu.org/licenses/>.
 * 
 **********************************************************************/
package de.jost_net.JVerein.keys;

import java.util.Arrays;

import de.jost_net.JVerein.Einstellungen;
import de.willuhn.util.ApplicationException;

/**
 * Schreibrechte dieser Installation. Ein gesetzter Schreibschutz wird nur in
 * der lokalen Settings-Datei gespeichert, nicht in der Datenbank. So kann jede
 * Installation, die auf dieselbe Datenbank zugreift, andere Rechte haben.
 * 
 * Ohne Einstellung ist alles erlaubt.
 * 
 * Das ist ein Schutz vor versehentlichen Änderungen, kein Zugriffsschutz: Wer
 * das Programm bedient, kann den Schreibschutz auch wieder ausschalten.
 */
public enum Schreibrecht
{
  MITGLIEDER("mitglieder", "Mitgliederdaten"),
  BEITRAGSDATEN("beitragsdaten", "Bankverbindung und Beiträge"),
  BUCHHALTUNG("buchhaltung", "Buchhaltung"),
  ZAHLUNGEN("zahlungen", "Lastschriften und Überweisungen"),
  EINSTELLUNGEN("einstellungen", "Einstellungen");

  private static final String PREFIX = "schreibschutz.";

  private final String key;

  private final String text;

  private Schreibrecht(String key, String text)
  {
    this.key = PREFIX + key;
    this.text = text;
  }

  public String getText()
  {
    return text;
  }

  public boolean isErlaubt()
  {
    return !Einstellungen.getSettingBoolean(key, false);
  }

  public static boolean isAllesErlaubt()
  {
    return Arrays.stream(values()).allMatch(Schreibrecht::isErlaubt);
  }

  public void setErlaubt(boolean erlaubt)
  {
    Einstellungen.setSettingBoolean(key, !erlaubt);
  }

  /**
   * Wirft eine Exception, wenn der Bereich schreibgeschützt ist.
   */
  public void pruefe() throws ApplicationException
  {
    if (!isErlaubt())
    {
      throw new ApplicationException("Schreibschutz: Diese Installation darf "
          + "den Bereich \"" + text + "\" nicht ändern.");
    }
  }
}
