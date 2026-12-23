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
package de.jost_net.JVerein.server;

import java.rmi.RemoteException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import de.jost_net.JVerein.Einstellungen;
import de.jost_net.JVerein.Einstellungen.Property;
import de.jost_net.JVerein.keys.Schreibschutz;
import de.jost_net.JVerein.keys.SepaMandatIdSource;
import de.willuhn.datasource.db.AbstractDBObject;
import de.willuhn.util.ApplicationException;

/**
 * Basis aller DB-Klassen. Prüft vor jedem Schreiben zentral, ob diese
 * Installation das ändern darf, siehe {@link Schreibschutz}.
 */
public abstract class AbstractSchreibschutzDBObject extends AbstractDBObject
{
  private static final long serialVersionUID = 1L;

  /**
   * Tabellen, die auch bei {@link Schreibschutz#OHNE_BANK} änderbar sind. Neue
   * Tabellen sind damit erst einmal gesperrt.
   */
  private static final Set<String> OHNE_BANK = Set.of("mitglied",
      "mitgliedfoto", "zusatzfelder", "eigenschaften", "wiedervorlage",
      "lehrgang", "arbeitseinsatz", "beleg", "belegmitglied", "mail",
      "mailempfaenger", "mailanhang", "suchprofil");

  /**
   * Felder des Mitglieds, die zur Bankverbindung und zum Beitrag gehören.
   */
  private static final Set<String> BEITRAGSFELDER = Set.of("zahlungsweg",
      "zahlungsrhytmus", "zahlungstermin", "mandatdatum", "mandatversion",
      "mandatid", "bic", "iban", "kontoinhaber", "beitragsgruppe",
      "individuellerbeitrag", "zahlerid", "altzahler");

  /**
   * Mitglieder, die diese Installation seit dem Programmstart angelegt hat.
   */
  private static final Set<String> NEUE_MITGLIEDER = ConcurrentHashMap
      .newKeySet();

  protected AbstractSchreibschutzDBObject() throws RemoteException
  {
    super();
  }

  @Override
  public void insert() throws RemoteException, ApplicationException
  {
    pruefeInsert();
    super.insert();
    if ("mitglied".equals(getTableName()))
    {
      NEUE_MITGLIEDER.add(getID());
    }
  }

  @Override
  public void store() throws RemoteException, ApplicationException
  {
    // Neue Objekte werden in insert() geprüft
    if (!isNewObject())
    {
      pruefeUpdate();
    }
    super.store();
  }

  @Override
  public void delete() throws RemoteException, ApplicationException
  {
    if (!isNewObject())
    {
      pruefeDelete();
    }
    super.delete();
  }

  private void pruefeInsert() throws RemoteException, ApplicationException
  {
    // Zu einem neuen Mitglied gehören auch die sekundären Beitragsgruppen
    if (!"sekundaerebeitragsgruppe".equals(getTableName())
        || Schreibschutz.aktuell() != Schreibschutz.OHNE_BANK
        || !NEUE_MITGLIEDER.contains(String.valueOf(getMitgliedId())))
    {
      pruefeTabelle();
    }
  }

  private void pruefeDelete() throws RemoteException, ApplicationException
  {
    // Mit dem Mitglied verschwinden auch Bankverbindung und Beitragsdaten
    if ("mitglied".equals(getTableName()))
    {
      Schreibschutz.pruefe();
    }
    pruefeTabelle();
  }

  private void pruefeUpdate() throws RemoteException, ApplicationException
  {
    Schreibschutz schutz = Schreibschutz.aktuell();
    if (schutz == Schreibschutz.ALLES_ERLAUBT)
    {
      return;
    }
    Set<String> geaendert = getGeaenderteFelder();
    geaendert.remove("letzteaenderung");
    if (!isMandatIdEditierbar())
    {
      geaendert.remove("mandatid");
    }
    if (geaendert.isEmpty())
    {
      return;
    }
    pruefeTabelle();
    if ("mitglied".equals(getTableName())
        && !Collections.disjoint(geaendert, BEITRAGSFELDER))
    {
      throw schutz.gesperrt();
    }
  }

  private void pruefeTabelle() throws RemoteException, ApplicationException
  {
    Schreibschutz schutz = Schreibschutz.aktuell();
    if (schutz == Schreibschutz.ALLES_ERLAUBT
        || (schutz == Schreibschutz.OHNE_BANK
            && (OHNE_BANK.contains(getTableName()) || isBelegZaehler())))
    {
      return;
    }
    throw schutz.gesperrt();
  }

  /**
   * Der Zähler wird beim Speichern von Belegen hochgezählt.
   */
  private boolean isBelegZaehler() throws RemoteException
  {
    return "einstellungneu".equals(getTableName())
        && String.valueOf(getAttribute("name")).startsWith("beleg_zaehler");
  }

  private Object getMitgliedId() throws RemoteException
  {
    Object mitglied = getAttribute("mitglied");
    return mitglied instanceof AbstractDBObject
        ? ((AbstractDBObject) mitglied).getID()
        : mitglied;
  }

  /**
   * Außer bei individuellen Mandat-IDs wird die ID aus anderen Feldern
   * berechnet und beim Speichern nur nachgetragen.
   */
  private static boolean isMandatIdEditierbar() throws RemoteException
  {
    return (Integer) Einstellungen.getEinstellung(
        Property.SEPAMANDATIDSOURCE) == SepaMandatIdSource.INDIVIDUELL;
  }

  /**
   * Masken schreiben alle Felder zurück, auch die unveränderten. Dabei wird aus
   * einem leeren Feld (null) ein leerer Text. Das ist keine Änderung.
   */
  private Set<String> getGeaenderteFelder() throws RemoteException
  {
    Set<String> felder = new HashSet<>();
    AbstractDBObject alt = null;
    for (String feld : getAttributeNames())
    {
      if (!hasChanged(feld))
      {
        continue;
      }
      if (alt == null)
      {
        alt = (AbstractDBObject) getService().createObject(getClass(), getID());
      }
      if (!gleich(alt.getAttribute(feld), getAttribute(feld)))
      {
        felder.add(feld.toLowerCase());
      }
    }
    return felder;
  }

  private static boolean gleich(Object alt, Object neu) throws RemoteException
  {
    if (alt instanceof byte[] && neu instanceof byte[])
    {
      return Arrays.equals((byte[]) alt, (byte[]) neu);
    }
    return Objects.equals(normiere(alt), normiere(neu));
  }

  private static Object normiere(Object wert) throws RemoteException
  {
    if (wert instanceof AbstractDBObject)
    {
      return ((AbstractDBObject) wert).getID();
    }
    if (wert instanceof Long || wert instanceof Integer)
    {
      return wert.toString();
    }
    return "".equals(wert) ? null : wert;
  }
}
