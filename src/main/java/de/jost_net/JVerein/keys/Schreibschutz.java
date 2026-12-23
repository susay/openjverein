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

import java.util.stream.Stream;

import de.jost_net.JVerein.Einstellungen;
import de.willuhn.util.ApplicationException;

/**
 * Was diese Installation ändern darf. Steht nur in der lokalen Settings-Datei,
 * nicht in der Datenbank. So kann jeder Rechner eine andere Stufe haben. Ohne
 * Einstellung ist alles erlaubt.
 * 
 * Das ist ein Schutz vor versehentlichen Änderungen, kein Zugriffsschutz: Wer
 * das Programm bedient, kann ihn auch wieder ausschalten.
 */
public enum Schreibschutz
{
  ALLES_ERLAUBT(0, "Alles erlaubt", "Nichts ist gesperrt."),
  OHNE_BANK(1, "Alles außer Bank",
      "Mitglieder anlegen und ändern. Gesperrt sind Buchungen, Lastschriften, "
          + "Überweisungen, Beitragsgruppen und Einstellungen. Bankverbindung "
          + "und Beitrag lassen sich nur bei neuen Mitgliedern eintragen."),
  NUR_LESEN(2, "Nur lesen", "Alles ansehen, nichts ändern.");

  private static final String KEY = "schreibschutz";

  private final int key;

  private final String text;

  private final String beschreibung;

  private Schreibschutz(int key, String text, String beschreibung)
  {
    this.key = key;
    this.text = text;
    this.beschreibung = beschreibung;
  }

  public String getBeschreibung()
  {
    return beschreibung;
  }

  public static Schreibschutz aktuell()
  {
    int key = Einstellungen.getSettingInt(KEY, -1);
    return Stream.of(values()).filter(s -> s.key == key).findFirst()
        .orElseGet(Schreibschutz::ausFruehererVersion);
  }

  /**
   * Früher gab es fünf einzelne Sperren. Was keiner Stufe entspricht, wird zur
   * strengeren.
   */
  private static Schreibschutz ausFruehererVersion()
  {
    if (Einstellungen.getSettingBoolean(KEY + ".mitglieder", false))
    {
      return NUR_LESEN;
    }
    return Stream.of("beitragsdaten", "buchhaltung", "zahlungen",
        "einstellungen")
        .anyMatch(s -> Einstellungen.getSettingBoolean(KEY + "." + s, false))
            ? OHNE_BANK
            : ALLES_ERLAUBT;
  }

  public void speichere()
  {
    Einstellungen.setSettingInt(KEY, key);
  }

  /**
   * Für alles, was nur ohne Schreibschutz geht.
   */
  public static void pruefe() throws ApplicationException
  {
    if (aktuell() != ALLES_ERLAUBT)
    {
      throw aktuell().gesperrt();
    }
  }

  public ApplicationException gesperrt()
  {
    // Kurz, damit die Meldung in die Statuszeile passt
    return new ApplicationException(
        "Schreibschutz \"" + text + "\": gesperrt.");
  }

  @Override
  public String toString()
  {
    return text;
  }
}
