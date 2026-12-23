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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import de.jost_net.JVerein.Einstellungen;
import de.jost_net.JVerein.Einstellungen.Property;
import de.jost_net.JVerein.keys.Schreibrecht;
import de.jost_net.JVerein.keys.SepaMandatIdSource;
import de.willuhn.datasource.db.AbstractDBObject;
import de.willuhn.util.ApplicationException;

/**
 * Basis aller DB-Klassen. Prüft vor jedem Schreiben zentral, ob diese
 * Installation den Bereich ändern darf, siehe {@link Schreibrecht}.
 */
public abstract class AbstractSchreibschutzDBObject extends AbstractDBObject
{
  private static final long serialVersionUID = 1L;

  /**
   * Schreibrechte je Tabelle. Es genügt eines der genannten Rechte.
   */
  private static final Map<String, Set<Schreibrecht>> RECHTE = new HashMap<>();

  static
  {
    erlaube(Set.of(Schreibrecht.MITGLIEDER), "mitglied", "mitgliedfoto",
        "zusatzfelder", "eigenschaften", "wiedervorlage", "lehrgang",
        "arbeitseinsatz", "belegmitglied", "mitglieddokument");
    erlaube(Set.of(Schreibrecht.BEITRAGSDATEN), "sekundaerebeitragsgruppe",
        "mitgliednextbgruppe", "zusatzbetrag", "zusatzbetragvorlage",
        "beitragsgruppe", "altersstaffel");
    erlaube(Set.of(Schreibrecht.BUCHHALTUNG), "buchung", "konto",
        "anfangsbestand", "buchungsart", "buchungsklasse", "steuer", "projekt",
        "sollbuchung", "sollbuchungposition", "rechnung", "abrechnungslauf",
        "lastschrift", "zusatzbetragabrechnungslauf", "jahresabschluss",
        "wirtschaftsplan", "wirtschaftsplanitem", "spendenbescheinigung",
        "belegbuchung", "belegkonto", "buchungdokument", "qifimporthead", "qifimportpos");
    erlaube(Set.of(Schreibrecht.EINSTELLUNGEN), "einstellungneu",
        "felddefinition", "eigenschaft", "eigenschaftgruppe", "lesefeld",
        "formular", "formularfeld", "vorlage", "mailvorlage", "lehrgangsart",
        "adresstyp", "beleggruppe");
    // Werden sowohl für Mitglieder als auch für die Buchhaltung gebraucht
    erlaube(Set.of(Schreibrecht.MITGLIEDER, Schreibrecht.BUCHHALTUNG), "beleg",
        "mail", "mailempfaenger", "mailanhang", "suchprofil",
        "kursteilnehmer");
  }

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

  private static void erlaube(Set<Schreibrecht> rechte, String... tabellen)
  {
    for (String tabelle : tabellen)
    {
      RECHTE.put(tabelle, rechte);
    }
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
    if ("sekundaerebeitragsgruppe".equals(getTableName())
        && Schreibrecht.MITGLIEDER.isErlaubt()
        && NEUE_MITGLIEDER.contains(String.valueOf(getMitgliedId())))
    {
      return;
    }
    pruefeTabelle();
  }

  private void pruefeDelete() throws RemoteException, ApplicationException
  {
    pruefeTabelle();
    // Mit dem Mitglied verschwinden auch Bankverbindung und Beitragsdaten
    if ("mitglied".equals(getTableName()))
    {
      Schreibrecht.BEITRAGSDATEN.pruefe();
    }
  }

  private void pruefeUpdate() throws RemoteException, ApplicationException
  {
    if (Schreibrecht.isAllesErlaubt())
    {
      return;
    }
    List<String> geaendert = getGeaenderteFelder();
    if (geaendert.isEmpty())
    {
      return;
    }
    if (!"mitglied".equals(getTableName()))
    {
      pruefeTabelle();
      return;
    }
    for (String feld : geaendert)
    {
      if ("letzteaenderung".equals(feld))
      {
        continue;
      }
      if (!BEITRAGSFELDER.contains(feld))
      {
        Schreibrecht.MITGLIEDER.pruefe();
      }
      else if (!"mandatid".equals(feld) || isMandatIdEditierbar())
      {
        Schreibrecht.BEITRAGSDATEN.pruefe();
      }
    }
  }

  private void pruefeTabelle() throws RemoteException, ApplicationException
  {
    // Die Zähler werden beim Speichern von Belegen und Rechnungen hochgezählt
    if ("einstellungneu".equals(getTableName()))
    {
      String name = String.valueOf(getAttribute("name"));
      if (name.startsWith("beleg_zaehler")
          || name.equals(Property.RECHNUNG_ZAHLER.getKey()))
      {
        return;
      }
    }
    Set<Schreibrecht> rechte = getRechte(getTableName());
    if (rechte.stream().noneMatch(Schreibrecht::isErlaubt))
    {
      rechte.iterator().next().pruefe();
    }
  }

  /**
   * Unbekannte Tabellen gehören zur Buchhaltung, damit neue Tabellen nicht
   * ungeschützt sind.
   */
  static Set<Schreibrecht> getRechte(String tabelle)
  {
    return RECHTE.getOrDefault(tabelle, Set.of(Schreibrecht.BUCHHALTUNG));
  }

  static boolean isZugeordnet(String tabelle)
  {
    return RECHTE.containsKey(tabelle);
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
  private List<String> getGeaenderteFelder() throws RemoteException
  {
    List<String> felder = new ArrayList<>();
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
