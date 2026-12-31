package de.jost_net.JVerein.io;

import java.io.File;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.rmi.RemoteException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.text.ParseException;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import jakarta.mail.internet.AddressException;

import de.jost_net.JVerein.Einstellungen;
import de.jost_net.JVerein.Einstellungen.Property;
import de.jost_net.JVerein.io.Adressbuch.Adressaufbereitung;
import de.jost_net.JVerein.keys.ArtBeitragsart;
import de.jost_net.JVerein.keys.Beitragsmodel;
import de.jost_net.JVerein.keys.Datentyp;
import de.jost_net.JVerein.keys.SepaMandatIdSource;
import de.jost_net.JVerein.keys.Staat;
import de.jost_net.JVerein.keys.Zahlungsrhythmus;
import de.jost_net.JVerein.keys.Zahlungstermin;
import de.jost_net.JVerein.keys.Zahlungsweg;
import de.jost_net.JVerein.rmi.Mitgliedstyp;
import de.jost_net.JVerein.rmi.Beitragsgruppe;
import de.jost_net.JVerein.rmi.SekundaereBeitragsgruppe;
import de.jost_net.JVerein.rmi.Felddefinition;
import de.jost_net.JVerein.rmi.Eigenschaft;
import de.jost_net.JVerein.rmi.Eigenschaften;
import de.jost_net.JVerein.rmi.Mitglied;
import de.jost_net.JVerein.rmi.Zusatzfelder;
import de.jost_net.JVerein.server.EigenschaftenNode;
import de.jost_net.JVerein.util.Datum;
import de.jost_net.JVerein.util.EmailValidator;
import de.jost_net.JVerein.DBTools.DBTransaction;
import de.jost_net.OBanToo.SEPA.IBAN;
import de.jost_net.OBanToo.SEPA.SEPAException;
import de.willuhn.datasource.rmi.DBIterator;
import de.willuhn.datasource.rmi.ObjectNotFoundException;
import de.willuhn.jameica.gui.dialogs.YesNoDialog;
import de.willuhn.logging.Logger;
import de.willuhn.util.ApplicationException;
import de.willuhn.util.ProgressMonitor;

public class MitgliederImport implements Importer
{
  /** So speichern Tabellenkalkulationen lange Zahlen, z. B. 4,91712E+11 */
  private static final String GERUNDET = "(?i)\\d([.,]\\d+)?E\\+?\\d+";

  @Override
  public void doImport(Object context, IOFormat format, File file,
      String encoding, ProgressMonitor monitor) throws Exception
  {
    ResultSet results;
    try
    {
      Properties props = new java.util.Properties();
      props.put("separator", ";");
      props.put("suppressHeaders", "false");
      props.put("charset", encoding);
      String path = file.getParent();
      String fil = file.getName();
      int pos = fil.lastIndexOf('.');
      props.put("fileExtension", fil.substring(pos));

      Class.forName("org.relique.jdbc.csv.CsvDriver");
      Connection conn = DriverManager.getConnection("jdbc:relique:csv:" + path,
          props);
      Statement stmt = conn.createStatement(ResultSet.TYPE_SCROLL_SENSITIVE,
          ResultSet.CONCUR_READ_ONLY);
      results = stmt
          .executeQuery("SELECT * FROM \"" + fil.substring(0, pos) + "\"");

      try
      {
        results.findColumn(Spalte.ID.getName());
        boolean showDialog = false;
        String id = null;
        Integer intId = null;
        while (results.next())
        {
          id = Spalte.ID.getString(results);
          if (id != null && !id.isBlank())
          {
            try
            {
              intId = Integer.parseInt(id);
              if (intId > 0)
              {
                showDialog = true;
                break;
              }
            }
            catch (NumberFormatException ex)
            {
              throw new ApplicationException("Zeile " + (results.getRow() + 1)
                  + ": Mitglied ID " + id + " ist keine gültige Integer Zahl.");
            }
          }
        }

        if (showDialog)
        {
          YesNoDialog dialog = new YesNoDialog(YesNoDialog.POSITION_CENTER);
          dialog.setTitle("Mitglieder überschreiben");
          dialog.setText("In der Importdatei ist die Spalte \"id\" vorhanden,\n"
              + "es werden die Felder der existierenden Mitglieder mit dieser ID\n"
              + "geändert und ggf. geleert.\n" + "Soll fortgefahren werden?");
          if (!(boolean) dialog.open())
          {
            throw new ApplicationException("Import abgebrochen");
          }
        }
      }
      catch (SQLException e)
      {
        // id nicht vorhanden
      }
      results.beforeFirst();

      /* Zusatzfelder ermitteln und in Liste ablegen */
      DBIterator<Felddefinition> felddefinitionIt = Einstellungen.getDBService()
          .createList(Felddefinition.class);
      LinkedList<Felddefinition> zusfeldList = new LinkedList<>();
      for (int i = 0; i < felddefinitionIt.size(); i++)
      {
        Felddefinition f = (Felddefinition) felddefinitionIt.next();
        if (hatSpalte(results, "zusatzfeld_" + f.getName()))
        {
          zusfeldList.add(f);
        }
      }

      /* Eigenschaften ermitteln und in Liste ablegen */
      DBIterator<Eigenschaft> eigenschaftenIt = Einstellungen.getDBService()
          .createList(Eigenschaft.class);
      LinkedList<Eigenschaft> eigenschaftList = new LinkedList<>();
      for (int i = 0; i < eigenschaftenIt.size(); i++)
      {
        Eigenschaft e = (Eigenschaft) eigenschaftenIt.next();
        if (hatSpalte(results, "eigenschaft_" + e.getBezeichnung()))
        {
          eigenschaftList.add(e);
        }
      }

      /* Sekundaere Beitragsgruppen ermitteln und in Liste ablegen */
      DBIterator<Beitragsgruppe> beitragsgruppenIt = Einstellungen
          .getDBService().createList(Beitragsgruppe.class);
      LinkedList<Beitragsgruppe> sekundaerList = new LinkedList<>();
      for (int i = 0; i < beitragsgruppenIt.size(); i++)
      {
        Beitragsgruppe bg = (Beitragsgruppe) beitragsgruppenIt.next();
        if (hatSpalte(results, "sekundaer_" + bg.getBezeichnung()))
        {
          sekundaerList.add(bg);
        }
      }

      meldeUnbekannteSpalten(results.getMetaData(), zusfeldList,
          eigenschaftList, sekundaerList, monitor);
      Spalte typSpalte = getMitgliedstypSpalte(results, monitor);

      DBTransaction.starten();
      int anz = 0;
      int zeilen = results.getFetchSize();
      // Zeilen mit voll_zahlerid werden erst im zweiten Durchlauf
      // verarbeitet, damit der Vollzahler unabhängig von der Reihenfolge in der
      // Datei bereits gespeichert ist.
      ZeilenDurchlauf durchlauf = new ZeilenDurchlauf(results);
      int verarbeitet = 0;
      while (durchlauf.next())
      {
        // Die Kopfzeile zählt im ResultSet nicht mit, in der CSV-Datei schon
        anz = results.getRow() + 1;
        verarbeitet++;
        monitor.setPercentComplete(verarbeitet * 100 / zeilen);

        String id = null;
        String tmpId = null;
        Integer integerId = null;
        if (Spalte.ID.istVorhanden(results))
        {
          tmpId = Spalte.ID.getString(results);
        }

        try
        {
          if (tmpId != null && !tmpId.isBlank())
          {
            integerId = Integer.parseInt(tmpId);
            if (integerId > 0)
            {
              // Wenn die Spalte id existiert und ein existierendes Mitglied
              // adressiert, sollen bestehende Mitglieder überschrieben werden,
              // dann nehmen wir die ID
              id = tmpId;
            }
            else if (durchlauf.istLokaleIdVergeben(integerId))
            {
              throw new ApplicationException(
                  "Zeile " + anz + ": Mitglied ID " + tmpId
                      + " wurde bereits bei einem anderen Mitglied verwendet.");
            }
          }
        }
        catch (NumberFormatException ex)
        {
          throw new ApplicationException("Zeile " + anz + ": Mitglied ID "
              + tmpId + " ist keine gültige Integer Zahl.");
        }

        boolean neu = id == null;

        Mitglied m = null;
        try
        {
          m = (Mitglied) Einstellungen.getDBService()
              .createObject(Mitglied.class, id);
        }
        catch (ObjectNotFoundException e)
        {
          throw new ApplicationException(
              "Zeile " + anz + ": Mitglied mit ID " + id + " nicht vorhanden.");
        }

        String mitgliedstyp = lies(results, typSpalte, neu);
        if (mitgliedstyp != null)
        {
          if (mitgliedstyp.isEmpty())
          {
            mitgliedstyp = Mitgliedstyp.MITGLIED;
          }
          try
          {
            Mitgliedstyp mt = (Mitgliedstyp) Einstellungen.getDBService()
                .createObject(Mitgliedstyp.class, mitgliedstyp);
            m.setMitgliedstyp(Long.valueOf(mt.getID()));
          }
          catch (ObjectNotFoundException e)
          {
            throw new ApplicationException("Zeile " + anz
                + ": Mitgliedstyp nicht vorhanden: " + mitgliedstyp);
          }
        }
        boolean mitglied = m.getMitgliedstyp().getID()
            .equals(Mitgliedstyp.MITGLIED);

        String personenart = lies(results, Spalte.PERSONENART, neu);
        if (personenart != null)
        {
          m.setPersonenart(personenart.isEmpty() ? "N" : personenart);
        }
        boolean natuerlichePerson = m.getPersonenart().equalsIgnoreCase("n");

        ersetzeText(results, Spalte.ADRESSIERUNGSZUSATZ, neu,
            m::setAdressierungszusatz);

        if (mitglied)
        {
          String eintritt = liesPflicht(results, Spalte.EINTRITT, neu,
              (Boolean) Einstellungen
                  .getEinstellung(Property.EINTRITTSDATUMPFLICHT),
              anz, "Mitglied muss ein Eintrittsdatum haben!");
          if (!eintritt.isEmpty())
          {
            m.setEintritt(
                parseDatum(eintritt, Spalte.EINTRITT.getName(), anz, monitor));
          }
        }

        String austritt = lies(results, Spalte.AUSTRITT);
        if (!austritt.isEmpty())
        {
          Date austrittsdatum = parseDatum(austritt, Spalte.AUSTRITT.getName(),
              anz, monitor);
          if (m.getEintritt() != null && austrittsdatum.before(m.getEintritt()))
          {
            throw new ApplicationException(
                "Zeile " + anz + ": Austritt kann nicht vor Eintritt liegen");
          }
          m.setAustritt(austrittsdatum);
        }

        ersetzeText(results, Spalte.ANREDE, neu, m::setAnrede);

        // Beitragsgruppe nur bei Mitgliedern möglich
        if (mitglied && Spalte.BEITRAGSGRUPPE.istVorhanden(results))
        {
          String beitragsgruppe = Spalte.BEITRAGSGRUPPE.getString(results);
          DBIterator<Beitragsgruppe> it = Einstellungen.getDBService()
              .createList(Beitragsgruppe.class);
          it.addFilter("bezeichnung = ?", beitragsgruppe);
          it.addFilter("IFNULL(sekundaer, 0) IS FALSE");
          if (!it.hasNext())
          {
            throw new ApplicationException("Zeile " + anz
                + ": Beitragsgruppe nicht gefunden: " + beitragsgruppe);
          }
          Beitragsgruppe bg = (Beitragsgruppe) it.next();
          if (it.hasNext())
          {
            throw new ApplicationException("Beitragsgruppe mit dem Namen "
                + beitragsgruppe + " ist mehrfach vorhanden");
          }
          m.setBeitragsgruppe(bg);
          if (bg.getBeitragsArt() != ArtBeitragsart.FAMILIE_ANGEHOERIGER)
          {
            m.setVollZahlerID(null);
          }
        }
        else if (mitglied && neu)
        {
          throw spalteFehlt("Beitragsgruppe fehlt.", Spalte.BEITRAGSGRUPPE);
        }

        // Vollzahler nur bei Mitgliedern und Beitragsgruppe
        // Familenangehörigen möglich
        if (mitglied && m.getBeitragsgruppe()
            .getBeitragsArt() == ArtBeitragsart.FAMILIE_ANGEHOERIGER)
        {
          String zahlerId = durchlauf.getVollzahlerId();
          if (zahlerId != null && !zahlerId.isBlank())
          {
            DBIterator<Mitglied> it = Einstellungen.getDBService()
                .createList(Mitglied.class);
            it.addFilter("id = ?", zahlerId);
            if (!it.hasNext())
            {
              throw new ApplicationException(
                  "Zeile " + anz + ": Vollzahler nicht gefunden: " + zahlerId);
            }
            m.setVollZahlerID(Long.parseLong(zahlerId));
          }
          else
          {
            if (neu)
            {
              throw new ApplicationException(
                  "Zeile " + anz + ": Vollzahler Id ist nicht gesetzt. ");
            }
          }
        }

        if ((Boolean) Einstellungen
            .getEinstellung(Property.INDIVIDUELLEBEITRAEGE)
            && Spalte.INDIVIDUELLERBEITRAG.istVorhanden(results))
        {
          String individuellerBeitrag = lies(results,
              Spalte.INDIVIDUELLERBEITRAG);
          if (individuellerBeitrag.isBlank())
          {
            m.setIndividuellerBeitrag(null);
          }
          else
          {
            individuellerBeitrag = individuellerBeitrag.replace(",", ".");
            m.setIndividuellerBeitrag(new BigDecimal(individuellerBeitrag)
                .setScale(2, RoundingMode.HALF_UP));
          }
        }

        String zahlungsweg = lies(results, Spalte.ZAHLUNGSWEG, neu);
        if (zahlungsweg != null)
        {
          if (zahlungsweg.isEmpty())
          {
            m.setZahlungsweg(
                (Integer) Einstellungen.getEinstellung(Property.ZAHLUNGSWEG));
          }
          else
          {
            int schluessel = ganzzahl(zahlungsweg, Spalte.ZAHLUNGSWEG.getName(),
                anz);
            if (Zahlungsweg.get(schluessel) == null)
            {
              throw new ApplicationException(
                  "Zeile " + anz + ": Zahlungsweg ungültig: " + zahlungsweg);
            }
            m.setZahlungsweg(schluessel);
          }
        }
        boolean lastschrift = m
            .getZahlungsweg() == Zahlungsweg.BASISLASTSCHRIFT;

        // Außerhalb des monatlichen Modells gilt immer der Wert aus den
        // Einstellungen
        String zahlungsrhythmus = (Integer) Einstellungen.getEinstellung(
            Property.BEITRAGSMODEL) == Beitragsmodel.MONATLICH12631.getKey()
                ? lies(results, Spalte.ZAHLUNGSRHYTHMUS, neu)
                : "";
        if (zahlungsrhythmus != null)
        {
          m.setZahlungsrhythmus(zahlungsrhythmus.isEmpty()
              ? (Integer) Einstellungen.getEinstellung(Property.ZAHLUNGSRHYTMUS)
              : zahlungsrhythmus(zahlungsrhythmus, anz));
        }

        String zahlungstermin = (Integer) Einstellungen.getEinstellung(
            Property.BEITRAGSMODEL) == Beitragsmodel.FLEXIBEL.getKey()
                ? lies(results, Spalte.ZAHLUNGSTERMIN, neu)
                : null;
        if (zahlungstermin != null)
        {
          if (zahlungstermin.isEmpty())
          {
            m.setZahlungstermin(Zahlungstermin.MONATLICH.getKey());
          }
          else
          {
            int schluessel = ganzzahl(zahlungstermin,
                Spalte.ZAHLUNGSTERMIN.getName(), anz);
            if (Zahlungstermin.getByKey(schluessel) == null)
            {
              throw new ApplicationException("Zeile " + anz
                  + ": Ungültiger Zahlungstermin: " + zahlungstermin);
            }
            m.setZahlungstermin(schluessel);
          }
        }

        String mandatdatum = liesPflicht(results, Spalte.MANDATDATUM, neu,
            lastschrift, anz, "Mandatdatum fehlt");
        if (!mandatdatum.isEmpty())
        {
          m.setMandatDatum(parseDatum(mandatdatum, Spalte.MANDATDATUM.getName(),
              anz, monitor));
        }

        String mandatversion = lies(results, Spalte.MANDATVERSION, neu);
        if (mandatversion != null)
        {
          m.setMandatVersion(mandatversion.isEmpty() ? 0
              : ganzzahl(mandatversion, Spalte.MANDATVERSION.getName(), anz));
        }

        int mandatIdQuelle = (Integer) Einstellungen
            .getEinstellung(Property.SEPAMANDATIDSOURCE);
        if (mandatIdQuelle == SepaMandatIdSource.INDIVIDUELL
            || mandatIdQuelle == SepaMandatIdSource.EXTERNE_MITGLIEDSNUMMER
                && !mitglied)
        {
          String mandatid = liesPflicht(results, Spalte.MANDATID, neu,
              lastschrift, anz, "MandatId fehlt");
          if (!mandatid.isEmpty())
          {
            m.setMandatID(mandatid);
          }
        }

        String iban = liesPflicht(results, Spalte.IBAN, neu, lastschrift, anz,
            "IBAN fehlt");
        if (!iban.isEmpty())
        {
          try
          {
            m.setIban(new IBAN(iban.toUpperCase()).getIBAN());
          }
          catch (SEPAException e)
          {
            if (e.getFehler() == SEPAException.Fehler.UNGUELTIGES_LAND)
            {
              throw new ApplicationException(
                  "Zeile " + anz + ": IBAN Ungültiges Land: " + e.getMessage());
            }
            throw new ApplicationException(
                "Zeile " + anz + ": " + e.getMessage());
          }
        }
        else if (neu && !Spalte.IBAN.istVorhanden(results))
        {
          m.setIban("");
        }

        uebernimmText(results, Spalte.BIC, neu, m::setBic);
        // Ohne BIC in der Datei ergänzen wir sie aus der IBAN
        if ((neu || Spalte.BIC.istVorhanden(results)) && m.getBic().isEmpty()
            && m.getIban() != null && !m.getIban().isEmpty())
        {
          m.setBic(new IBAN(m.getIban()).getBIC());
        }

        String email = lies(results, Spalte.EMAIL);
        if (!email.isEmpty())
        {
          try
          {
            EmailValidator.isValid(email);
          }
          catch (AddressException e)
          {
            throw new ApplicationException(
                "Zeile " + anz + ": Ungültige Email-Adresse: " + email + " : "
                    + e.getMessage());
          }
        }
        uebernimmText(results, Spalte.EMAIL, neu, m::setEmail);

        if (mitglied && (Boolean) Einstellungen
            .getEinstellung(Property.EXTERNEMITGLIEDSNUMMER))
        {
          // Die Spalte ist auch beim Ändern eines Mitglieds Pflicht
          m.setExterneMitgliedsnummer(
              liesPflicht(results, Spalte.EXTERNEMITGLIEDSNUMMER, true, true,
                  anz, "Externe Mitgliedsnummer fehlt"));
        }
        else if (neu)
        {
          m.setExterneMitgliedsnummer(null);
        }

        // Bei Nicht-Mitgliedern ist die Spalte auch beim Ändern Pflicht
        String geburtsdatum = liesPflicht(results, Spalte.GEBURTSDATUM,
            neu || !mitglied,
            natuerlichePerson && (Boolean) Einstellungen
                .getEinstellung(mitglied ? Property.GEBURTSDATUMPFLICHT
                    : Property.NICHTMITGLIEDGEBURTSDATUMPFLICHT),
            anz, "Geburtsdatum fehlt");
        if (!geburtsdatum.isEmpty())
        {
          Date geburt = parseDatum(geburtsdatum, Spalte.GEBURTSDATUM.getName(),
              anz, monitor);
          if (geburt.after(new Date()))
          {
            throw new ApplicationException(
                "Zeile " + anz + ": Geburtsdatum liegt in der Zukunft");
          }
          m.setGeburtsdatum(geburt);
        }

        String geschlecht = lies(results, Spalte.GESCHLECHT, neu);
        if (geschlecht != null)
        {
          if (!geschlecht.isEmpty() && !geschlecht.equalsIgnoreCase("m")
              && !geschlecht.equalsIgnoreCase("w")
              && !geschlecht.equalsIgnoreCase("o"))
          {
            throw new ApplicationException(
                "Zeile " + anz + ": Ungültiges Geschlecht: " + geschlecht);
          }
          m.setGeschlecht(
              geschlecht.isEmpty() ? "o" : geschlecht.toLowerCase());
        }

        uebernimmText(results, Spalte.KONTOINHABER, neu, m::setKontoinhaber);

        String kuendigung = lies(results, Spalte.KUENDIGUNG);
        if (!kuendigung.isEmpty())
        {
          Date datum = datumOderWarnung(kuendigung, Spalte.KUENDIGUNG.getName(),
              anz, monitor);
          if (datum != null)
          {
            m.setKuendigung(datum);
          }
        }

        String sterbetag = lies(results, Spalte.STERBETAG);
        if (!sterbetag.isEmpty())
        {
          Date datum = datumOderWarnung(sterbetag, Spalte.STERBETAG.getName(),
              anz, monitor);
          if (datum != null)
          {
            m.setSterbetag(datum);
          }
        }

        String name = liesPflicht(results, Spalte.NAME, neu, true, anz,
            "Name fehlt");
        if (!name.isEmpty())
        {
          m.setName(name);
        }

        ersetzeText(results, Spalte.ORT, neu, m::setOrt);
        ersetzeText(results, Spalte.PLZ, neu, m::setPlz);

        String staat = lies(results, Spalte.STAAT);
        if (!staat.isEmpty())
        {
          Staat gefunden = Staat.getByKey(staat.toUpperCase());
          if (gefunden == null)
          {
            gefunden = Staat.getByText(staat.toUpperCase());
          }
          if (gefunden == null)
          {
            throw new ApplicationException(
                "Zeile " + anz + ": Staat nicht erkannt: " + staat);
          }
          m.setStaat(gefunden.getKey());
        }
        else if (neu && !Spalte.STAAT.istVorhanden(results))
        {
          m.setStaat("");
        }

        pruefePlz(lies(results, Spalte.PLZ), m.getStaatCode(), anz, monitor);

        ersetzeText(results, Spalte.STRASSE, neu, m::setStrasse);
        uebernimmTelefon(results, Spalte.TELEFONDIENSTLICH, neu,
            m::setTelefondienstlich, anz, monitor);
        uebernimmTelefon(results, Spalte.TELEFONPRIVAT, neu,
            m::setTelefonprivat, anz, monitor);
        uebernimmTelefon(results, Spalte.HANDY, neu, m::setHandy, anz, monitor);
        uebernimmText(results, Spalte.TITEL, neu, m::setTitel);
        uebernimmText(results, Spalte.VERMERK1, neu, m::setVermerk1);
        uebernimmText(results, Spalte.VERMERK2, neu, m::setVermerk2);

        String vorname = liesPflicht(results, Spalte.VORNAME, neu,
            natuerlichePerson, anz, "Vorname fehlt");
        if (!vorname.isEmpty())
        {
          m.setVorname(vorname);
        }

        // Eigenschaften prüfen
        try
        {
          m.checkEigenschaften(new EigenschaftenNode(m, eigenschaftList));
        }
        catch (RemoteException | ApplicationException ex)
        {
          throw new ApplicationException(
              "Zeile " + anz + ": " + ex.getMessage());
        }

        if (id == null)
        {
          m.setEingabedatum();
        }
        m.setLetzteAenderung();
        try
        {
          m.store();
        }
        catch (ApplicationException ae)
        {
          throw new ApplicationException(
              "Zeile " + anz + ": " + ae.getMessage());
        }
        // Mitglied der Zeile und lokale Id für spätere Referenzen merken
        durchlauf.gespeichert(anz, integerId, m.getID());

        for (Felddefinition f : zusfeldList)
        {
          String inhalt = results.getString("zusatzfeld_" + f.getName());

          Zusatzfelder zusatzfeld = null;
          // Bei vorhandenen Mitgliedern bereits vorhandenes Zusatzfeld suchen
          if (id != null)
          {
            DBIterator<Zusatzfelder> itZusatzfeld = Einstellungen.getDBService()
                .createList(Zusatzfelder.class);
            itZusatzfeld.addFilter("mitglied = ?", m.getID());
            itZusatzfeld.addFilter("felddefinition = ? ", f.getID());
            if (itZusatzfeld.hasNext())
            {
              zusatzfeld = itZusatzfeld.next();
            }
          }
          if (inhalt.length() != 0)
          {
            if (zusatzfeld == null)
            {
              zusatzfeld = (Zusatzfelder) Einstellungen.getDBService()
                  .createObject(Zusatzfelder.class, null);
              zusatzfeld.setMitglied(Integer.parseInt(m.getID()));
              zusatzfeld.setFelddefinition(Integer.parseInt(f.getID()));
            }

            switch (f.getDatentyp())
            {
              case Datentyp.DATUM:
                zusatzfeld.setFeldDatum(parseDatum(inhalt,
                    "zusatzfeld_" + f.getName(), anz, monitor));
                break;
              case Datentyp.GANZZAHL:
                try
                {
                  zusatzfeld.setFeldGanzzahl(Integer.parseInt(inhalt));
                }
                catch (NumberFormatException e)
                {
                  throw new ApplicationException("Zeile " + anz
                      + ": ungültiges Datenformat für zusatzfeld_" + f.getName()
                      + ": " + inhalt);
                }
                break;
              case Datentyp.JANEIN:
                if (inhalt.equalsIgnoreCase("true")
                    || inhalt.equalsIgnoreCase("ja")
                    || inhalt.equalsIgnoreCase("x"))
                {
                  zusatzfeld.setFeldJaNein(true);
                }
                else if (inhalt.equalsIgnoreCase("false")
                    || inhalt.equalsIgnoreCase("nein"))
                {
                  zusatzfeld.setFeldJaNein(false);
                }
                else
                {
                  throw new ApplicationException("Zeile " + anz
                      + ": ungültiges Datenformat für zusatzfeld_" + f.getName()
                      + ": " + inhalt);
                }
                break;
              case Datentyp.WAEHRUNG:
                inhalt = inhalt.replace(",", ".");
                try
                {
                  zusatzfeld.setFeldWaehrung(new BigDecimal(inhalt));
                }
                catch (NumberFormatException e)
                {
                  throw new ApplicationException("Zeile " + anz
                      + ": ungültiges Datenformat für zusatzfeld_" + f.getName()
                      + ": " + inhalt);
                }
                break;
              case Datentyp.ZEICHENFOLGE:
                zusatzfeld.setFeld(inhalt);
                break;
            }
            zusatzfeld.store();
          }
          // Wenn bei Existierenden Mitgliedern das Zusatzfeld in der
          // Importdatei leer ist, wird es gelöscht
          else if (id != null && zusatzfeld != null)
          {
            zusatzfeld.delete();
          }
        }

        for (Eigenschaft e : eigenschaftList)
        {
          String inhalt = results
              .getString("eigenschaft_" + e.getBezeichnung());
          // Bei vorhandenen Mitgliedern bereits vorhandene Eigenschaft suchen
          Eigenschaften eigenschaften = null;
          if (id != null)
          {
            DBIterator<Eigenschaften> itEigenschaften = Einstellungen
                .getDBService().createList(Eigenschaften.class);
            itEigenschaften.addFilter("mitglied = ?", m.getID());
            itEigenschaften.addFilter("eigenschaft = ? ", e.getID());
            if (itEigenschaften.hasNext())
            {
              eigenschaften = itEigenschaften.next();
            }
          }
          if (inhalt.length() != 0 && !inhalt.equalsIgnoreCase("false")
              && !inhalt.equalsIgnoreCase("nein")
              && !inhalt.equalsIgnoreCase("0"))
          {
            if (eigenschaften == null)
            {
              eigenschaften = (Eigenschaften) Einstellungen.getDBService()
                  .createObject(Eigenschaften.class, null);
              eigenschaften.setMitglied(m.getID());
              eigenschaften.setEigenschaft(e.getID());
              eigenschaften.store();
            }
          }
          // Vorhandene Eigenschaft ggf. entfernen
          else if (id != null && eigenschaften != null)
          {
            eigenschaften.delete();
          }
        }
        // Sekundaere-Beitragsgruppe nur bei Mitgliedern möglich
        if (m.getMitgliedstyp().getID().equals(Mitgliedstyp.MITGLIED))
        {
          for (Beitragsgruppe bg : sekundaerList)
          {
            String inhalt = results
                .getString("sekundaer_" + bg.getBezeichnung());
            SekundaereBeitragsgruppe sekundaer = null;
            if (id != null)
            {
              DBIterator<SekundaereBeitragsgruppe> itSekundaer = Einstellungen
                  .getDBService().createList(SekundaereBeitragsgruppe.class);
              itSekundaer.addFilter("mitglied = ?", m.getID());
              itSekundaer.addFilter("beitragsgruppe = ? ", bg.getID());
              if (itSekundaer.hasNext())
              {
                sekundaer = itSekundaer.next();
              }
            }
            if (inhalt.length() != 0 && !inhalt.equalsIgnoreCase("false")
                && !inhalt.equalsIgnoreCase("nein")
                && !inhalt.equalsIgnoreCase("0"))
            {
              if (sekundaer == null)
              {
                sekundaer = (SekundaereBeitragsgruppe) Einstellungen
                    .getDBService()
                    .createObject(SekundaereBeitragsgruppe.class, null);
                sekundaer.setMitglied(Integer.parseInt(m.getID()));
                sekundaer.setBeitragsgruppe(Integer.parseInt(bg.getID()));
                sekundaer.store();
              }
            }
            // Ggf. vorhandene Sekundäre Beitragsgruppe entfernen
            else if (id != null && sekundaer != null)
            {
              sekundaer.delete();
            }
          }
        }
        String text = "";
        if (id == null)
        {
          text = "Mitglied %s importiert.";
        }
        else
        {
          text = "Mitglied %s geändert.";
        }
        monitor.setStatusText(
            String.format(text, Adressaufbereitung.getNameVorname(m)));
      }

      // Jetzt werden die abweichenden Zahler Referenzen gesetzt. Das geht erst
      // jetzt, weil sie auf jedes Mitglied der Datei zeigen können.
      for (int zeile : durchlauf.getAbweichendeZeilen())
      {
        anz = zeile;
        results.absolute(zeile - 1);
        String abweichenderZahler = Spalte.ABWEICHENDE_ZAHLERID
            .getString(results);
        try
        {
          Integer intId = Integer.parseInt(abweichenderZahler);
          if (intId < 0)
          {
            String alteId = abweichenderZahler;
            abweichenderZahler = durchlauf.getEchteId(intId);
            if (abweichenderZahler == null)
            {
              throw new ApplicationException(
                  "Zeile " + anz + ": Abweichender Zahler für Id " + alteId
                      + " nicht gefunden.");
            }
          }
        }
        catch (NumberFormatException ex)
        {
          throw new ApplicationException(
              "Zeile " + anz + ": Abweichender Zahler Id " + abweichenderZahler
                  + " ist keine gültige Integer Zahl.");
        }
        String id = durchlauf.getIdDerZeile(anz);
        DBIterator<Mitglied> it = Einstellungen.getDBService()
            .createList(Mitglied.class);
        it.addFilter("id = ?", abweichenderZahler);
        if (!it.hasNext())
        {
          throw new ApplicationException("Zeile " + anz
              + ": Abweichenden Zahler nicht gefunden: " + abweichenderZahler);
        }
        Mitglied m = (Mitglied) Einstellungen.getDBService()
            .createObject(Mitglied.class, id);
        m.setAbweichenderZahlerID(Long.parseLong(abweichenderZahler));
        try
        {
          m.store();
        }
        catch (ApplicationException ae)
        {
          throw new ApplicationException(
              "Zeile " + anz + ": " + ae.getMessage());
        }
      }

      results.close();
      stmt.close();
      conn.close();
      DBTransaction.commit();
      monitor.setPercentComplete(100);
      monitor.setStatusText("Import komplett abgeschlossen.");
    }
    catch (Exception e)
    {
      DBTransaction.rollback();
      Logger.error("Fehler", e);
      // Nicht nur protokollieren, sonst meldet der Dialog einen Erfolg
      throw new ApplicationException("Import abgebrochen: " + e.getMessage(),
          e);
    }
  }

  /**
   * Alle festen Spalten, die der Import auswertet. Der Name in Kleinschreibung
   * ist der Name der Spalte in der Datei, umbenennen ändert also das Format der
   * Datei. Spalten, die Pflicht sein können, haben einen Hinweis für die
   * Fehlermeldung. Ob der Wert im Einzelfall fehlen darf, prüft der Import.
   */
  private enum Spalte
  {
    ABWEICHENDE_ZAHLERID,
    ADRESSIERUNGSZUSATZ,
    /** Alter Name von MITGLIEDSTYP, wird weiter angenommen */
    ADRESSTYP,
    ANREDE,
    AUSTRITT,
    BEITRAGSGRUPPE("Pflichtfeld bei Mitgliedern"),
    BIC,
    EINTRITT("Pflichtfeld laut Einstellungen"),
    EMAIL,
    EXTERNEMITGLIEDSNUMMER("Pflichtfeld laut Einstellungen"),
    GEBURTSDATUM("Pflichtfeld laut Einstellungen"),
    GESCHLECHT,
    HANDY,
    IBAN("Pflichtfeld bei Basislastschrift"),
    ID,
    INDIVIDUELLERBEITRAG,
    KONTOINHABER,
    KUENDIGUNG,
    MANDATDATUM("Pflichtfeld bei Basislastschrift"),
    MANDATID("Pflichtfeld bei Basislastschrift"),
    MANDATVERSION,
    MITGLIEDSTYP,
    NAME("Pflichtfeld"),
    ORT,
    PERSONENART,
    PLZ,
    STAAT,
    STERBETAG,
    STRASSE,
    TELEFONDIENSTLICH,
    TELEFONPRIVAT,
    TITEL,
    VERMERK1,
    VERMERK2,
    VOLL_ZAHLERID,
    VORNAME("Pflichtfeld bei natürlichen Personen"),
    ZAHLUNGSRHYTHMUS,
    ZAHLUNGSTERMIN,
    ZAHLUNGSWEG;

    private final String hinweis;

    Spalte()
    {
      this(null);
    }

    Spalte(String hinweis)
    {
      this.hinweis = hinweis;
    }

    /** Name der Spalte in der Datei. */
    String getName()
    {
      return name().toLowerCase(Locale.ROOT);
    }

    boolean istVorhanden(ResultSet results)
    {
      return hatSpalte(results, getName());
    }

    /** Inhalt der Spalte in der aktuellen Zeile. */
    String getString(ResultSet results) throws SQLException
    {
      return results.getString(getName());
    }

    /**
     * Hinweis in Klammern zum Anhängen an eine Fehlermeldung, leer wenn die
     * Spalte nie Pflicht ist.
     */
    String getHinweis()
    {
      return hinweis == null ? "" : " (" + hinweis + ")";
    }
  }

  @FunctionalInterface
  private interface TextFeld
  {
    void setze(String text) throws RemoteException;
  }

  private static boolean hatSpalte(ResultSet results, String spalte)
  {
    try
    {
      results.findColumn(spalte);
      return true;
    }
    catch (SQLException e)
    {
      return false;
    }
  }

  /** Inhalt der Zelle, leer wenn die Spalte fehlt. */
  private static String lies(ResultSet results, Spalte spalte)
      throws SQLException
  {
    if (!spalte.istVorhanden(results))
    {
      return "";
    }
    String wert = spalte.getString(results);
    return wert == null ? "" : wert;
  }

  /**
   * Inhalt der Zelle für Felder mit einem Standardwert. Leer heißt
   * Standardwert, null heißt nichts ändern: So bleibt bei einem vorhandenen
   * Mitglied der alte Wert, wenn die Spalte in der Datei fehlt.
   */
  private static String lies(ResultSet results, Spalte spalte, boolean neu)
      throws SQLException
  {
    return neu || spalte.istVorhanden(results) ? lies(results, spalte) : null;
  }

  /**
   * Inhalt der Zelle für Felder, die Pflicht sein können. Eine leere Zelle ist
   * dann immer ein Fehler, eine fehlende Spalte nur bei neuen Mitgliedern.
   */
  private static String liesPflicht(ResultSet results, Spalte spalte,
      boolean neu, boolean pflicht, int zeile, String meldung)
      throws SQLException, ApplicationException
  {
    String wert = lies(results, spalte);
    if (!pflicht || !wert.isEmpty())
    {
      return wert;
    }
    if (spalte.istVorhanden(results))
    {
      throw new ApplicationException(
          "Zeile " + zeile + ": " + meldung + spalte.getHinweis());
    }
    if (neu)
    {
      throw spalteFehlt(meldung.endsWith("!") ? meldung : meldung + ".",
          spalte);
    }
    return wert;
  }

  /** Übernimmt einen Text, eine leere Zelle löscht den alten Wert. */
  private static void ersetzeText(ResultSet results, Spalte spalte, boolean neu,
      TextFeld feld) throws SQLException, RemoteException
  {
    String wert = lies(results, spalte, neu);
    if (wert != null)
    {
      feld.setze(wert);
    }
  }

  /** Übernimmt einen Text, eine leere Zelle lässt den alten Wert stehen. */
  private static void uebernimmText(ResultSet results, Spalte spalte,
      boolean neu, TextFeld feld) throws SQLException, RemoteException
  {
    String wert = lies(results, spalte);
    if (!wert.isEmpty() || neu && !spalte.istVorhanden(results))
    {
      feld.setze(wert);
    }
  }

  /**
   * Übernimmt eine Telefonnummer. Wurde sie als Zahl gerundet, fehlen Ziffern.
   * Dann steht eine Warnung im Protokoll und der alte Wert bleibt stehen.
   */
  private static void uebernimmTelefon(ResultSet results, Spalte spalte,
      boolean neu, TextFeld feld, int zeile, ProgressMonitor monitor)
      throws SQLException, RemoteException
  {
    String wert = lies(results, spalte);
    if (wert.trim().matches(GERUNDET))
    {
      monitor.log("Warnung: Zeile " + zeile + ": " + spalte.getName() + " \""
          + wert + "\" ist eine gerundete Zahl und wird nicht übernommen. "
          + "Bitte die Spalte als Text formatieren");
      return;
    }
    uebernimmText(results, spalte, neu, feld);
  }

  /** Warnt, wenn einer deutschen Postleitzahl die führende Null fehlt. */
  private static void pruefePlz(String plz, String staat, int zeile,
      ProgressMonitor monitor)
  {
    boolean deutschland = staat == null || staat.isEmpty()
        || staat.equals(Staat.DE.getKey());
    if (deutschland && plz.trim().matches("\\d{4}"))
    {
      monitor.log("Warnung: Zeile " + zeile + ": plz \"" + plz
          + "\" hat nur vier Stellen. Fehlt die führende Null?");
    }
  }

  /** Liest den Zahlungsrhythmus, erlaubt sind die Nummer und der Text. */
  private static int zahlungsrhythmus(String wert, int zeile)
      throws ApplicationException
  {
    try
    {
      int schluessel = Integer.parseInt(wert);
      if (Zahlungsrhythmus.get(schluessel) != null)
      {
        return schluessel;
      }
    }
    catch (NumberFormatException e)
    {
      for (Zahlungsrhythmus z : Zahlungsrhythmus.getArray())
      {
        if (z.getText().equalsIgnoreCase(wert))
        {
          return z.getKey();
        }
      }
    }
    throw new ApplicationException(
        "Zeile " + zeile + ": Ungültiger Zahlungsrythmus: " + wert);
  }

  private static ApplicationException spalteFehlt(String meldung, Spalte spalte)
  {
    return new ApplicationException(
        meldung + " Pflichtspalte fehlt in der Datei: " + spalte.getName());
  }

  private static int ganzzahl(String wert, String spalte, int zeile)
      throws ApplicationException
  {
    try
    {
      return Integer.parseInt(wert);
    }
    catch (NumberFormatException e)
    {
      throw new ApplicationException(
          "Zeile " + zeile + ": " + spalte + " ist keine ganze Zahl: " + wert);
    }
  }

  /**
   * Liefert die Spalte mit dem Mitgliedstyp. Der alte Name adresstyp gilt
   * weiter, sonst würden Nicht-Mitglieder aus alten Dateien zu Mitgliedern.
   */
  private static Spalte getMitgliedstypSpalte(ResultSet results,
      ProgressMonitor monitor) throws ApplicationException
  {
    if (!Spalte.ADRESSTYP.istVorhanden(results))
    {
      return Spalte.MITGLIEDSTYP;
    }
    if (!Spalte.MITGLIEDSTYP.istVorhanden(results))
    {
      monitor.log("Hinweis: Die Spalte adresstyp heißt jetzt mitgliedstyp. "
          + "Der alte Name wird noch angenommen");
      return Spalte.ADRESSTYP;
    }
    throw new ApplicationException("Die Datei enthält mitgliedstyp und den "
        + "alten Namen adresstyp. Bitte nur mitgliedstyp verwenden.");
  }

  /**
   * Nennt Spalten, deren Inhalt nicht übernommen wird, zum Beispiel wegen eines
   * Tippfehlers oder weil das Zusatzfeld noch nicht angelegt ist.
   */
  private static void meldeUnbekannteSpalten(ResultSetMetaData meta,
      List<Felddefinition> zusatzfelder, List<Eigenschaft> eigenschaften,
      List<Beitragsgruppe> sekundaere, ProgressMonitor monitor)
      throws SQLException, RemoteException
  {
    Set<String> bekannt = new HashSet<>();
    for (Spalte spalte : Spalte.values())
    {
      bekannt.add(spalte.getName());
    }
    for (Felddefinition f : zusatzfelder)
    {
      bekannt.add(("zusatzfeld_" + f.getName()).toLowerCase(Locale.ROOT));
    }
    for (Eigenschaft e : eigenschaften)
    {
      bekannt
          .add(("eigenschaft_" + e.getBezeichnung()).toLowerCase(Locale.ROOT));
    }
    for (Beitragsgruppe bg : sekundaere)
    {
      bekannt
          .add(("sekundaer_" + bg.getBezeichnung()).toLowerCase(Locale.ROOT));
    }
    for (int i = 1; i <= meta.getColumnCount(); i++)
    {
      String spalte = meta.getColumnLabel(i);
      if (!bekannt.contains(spalte.toLowerCase(Locale.ROOT)))
      {
        monitor.log("Unbekannte Spalte, wird nicht importiert: " + spalte);
      }
    }
  }

  /**
   * Bestimmt vorab die Reihenfolge der Zeilen und merkt sich beim Import, aus
   * welcher Zeile welches Mitglied entstanden ist. Der Zustand gehört zu einem
   * Import, es gibt keine statischen Daten.
   * <p>
   * Ein Familienangehöriger braucht beim Speichern seinen Vollzahler. Deshalb
   * werden zuerst alle Zeilen ohne voll_zahlerid verarbeitet, danach die Zeilen
   * mit voll_zahlerid. Die voll_zahlerid wird dabei einmal vorab geprüft, so
   * dass Fehler vor dem ersten Speichern gemeldet werden. Die Zeilennummern in
   * den Meldungen sind immer die Zeilen der Datei. Die abweichenden Zahler
   * werden erst nach allen Mitgliedern gesetzt, siehe getAbweichendeZeilen().
   */
  static class ZeilenDurchlauf
  {
    private final ResultSet results;

    /** Namen der Spalten der Datei in Kleinschreibung */
    private final Set<String> spalten = new HashSet<>();

    /** Zeilen in der Reihenfolge, in der sie verarbeitet werden */
    private final List<Integer> reihenfolge = new ArrayList<>();

    /** Zeilen mit einem abweichenden Zahler in der Reihenfolge der Datei */
    private final List<Integer> abweichendeZeilen = new ArrayList<>();

    /**
     * Art der Beitragsgruppe nach Bezeichnung, jede Gruppe wird nur einmal
     * gelesen
     */
    private final Map<String, ArtBeitragsart> beitragsarten = new HashMap<>();

    /** Lokale (negative) Id der Datei -> echte Id */
    private final Map<Integer, String> lokaleIds = new HashMap<>();

    /** Zeile -> echte Id des Mitglieds, das aus der Zeile entstanden ist */
    private final Map<Integer, String> zeilenIds = new HashMap<>();

    private int position = 0;

    ZeilenDurchlauf(ResultSet results)
        throws SQLException, ApplicationException, RemoteException
    {
      this.results = results;
      ResultSetMetaData meta = results.getMetaData();
      for (int i = 1; i <= meta.getColumnCount(); i++)
      {
        spalten.add(meta.getColumnLabel(i).toLowerCase(Locale.ROOT));
      }
      planen();
    }

    /** Liefert die nächste Zeile in der Reihenfolge der Verarbeitung. */
    boolean next() throws SQLException
    {
      if (position >= reihenfolge.size())
      {
        return false;
      }
      return results.absolute(reihenfolge.get(position++) - 1);
    }

    int size()
    {
      return reihenfolge.size();
    }

    /** Zeilen mit abweichendem Zahler, in der Reihenfolge der Datei. */
    List<Integer> getAbweichendeZeilen()
    {
      return abweichendeZeilen;
    }

    /** Wurde die lokale Id schon bei einem anderen Mitglied verwendet? */
    boolean istLokaleIdVergeben(int lokaleId)
    {
      return lokaleIds.containsKey(lokaleId);
    }

    /**
     * Merkt sich das gespeicherte Mitglied der Zeile und, bei negativer Id, die
     * lokale Id.
     */
    void gespeichert(int zeile, Integer lokaleId, String echteId)
    {
      if (lokaleId != null && lokaleId < 0)
      {
        lokaleIds.put(lokaleId, echteId);
      }
      zeilenIds.put(zeile, echteId);
    }

    /** Echte Id des Mitglieds, das aus der Zeile entstanden ist. */
    String getIdDerZeile(int zeile)
    {
      return zeilenIds.get(zeile);
    }

    /** Echte Id zu einer lokalen Id oder null, wenn sie nicht vorkommt. */
    String getEchteId(int lokaleId)
    {
      return lokaleIds.get(lokaleId);
    }

    /**
     * Inhalt der Zelle der aktuellen Zeile, null wenn Spalte fehlt oder leer.
     */
    private String zelle(String spalte) throws SQLException
    {
      if (!spalten.contains(spalte))
      {
        return null;
      }
      String wert = results.getString(spalte);
      return wert == null || wert.isBlank() ? null : wert;
    }

    /**
     * Stehen in der aktuellen Zeile nur Trennzeichen? Excel schreibt solche
     * Zeilen, wenn unter den Daten einmal etwas stand.
     */
    private boolean istLeer() throws SQLException
    {
      for (String spalte : spalten)
      {
        if (zelle(spalte) != null)
        {
          return false;
        }
      }
      return true;
    }

    private void planen()
        throws SQLException, ApplicationException, RemoteException
    {
      List<Integer> ohneVollzahler = new ArrayList<>();
      List<Integer> mitVollzahler = new ArrayList<>();
      results.beforeFirst();
      while (results.next())
      {
        int zeile = results.getRow() + 1;
        String zahlerId = zelle(Spalte.VOLL_ZAHLERID.getName());
        if (istLeer())
        {
          continue;
        }
        if (zahlerId == null)
        {
          ohneVollzahler.add(zeile);
        }
        else
        {
          pruefeVollzahler(zeile, zahlerId);
          mitVollzahler.add(zeile);
        }
        if (zelle(Spalte.ABWEICHENDE_ZAHLERID.getName()) != null)
        {
          abweichendeZeilen.add(zeile);
        }
      }
      results.beforeFirst();
      reihenfolge.addAll(ohneVollzahler);
      reihenfolge.addAll(mitVollzahler);
    }

    /**
     * Prüft, ob die Zeile eine voll_zahlerid haben darf: nicht bei
     * Nicht-Mitgliedern und nur bei Beitragsgruppen der Art
     * Familienangehöriger.
     */
    private void pruefeVollzahler(int zeile, String zahlerId)
        throws SQLException, ApplicationException, RemoteException
    {
      String mitgliedstyp = zelle(Spalte.MITGLIEDSTYP.getName());
      if (mitgliedstyp == null)
      {
        mitgliedstyp = zelle(Spalte.ADRESSTYP.getName());
      }
      if (mitgliedstyp != null && !mitgliedstyp.equals(Mitgliedstyp.MITGLIED))
      {
        throw new ApplicationException("Zeile " + zeile
            + ": Für Nicht-Mitglieder ist keine Vollzahler Id erlaubt: "
            + zahlerId);
      }
      // Ohne Spalte beitragsgruppe ändert die Zeile ein vorhandenes Mitglied
      String beitragsgruppe = zelle(Spalte.BEITRAGSGRUPPE.getName());
      if (beitragsgruppe != null && beitragsart(zeile,
          beitragsgruppe) != ArtBeitragsart.FAMILIE_ANGEHOERIGER)
      {
        throw new ApplicationException("Zeile " + zeile
            + ": Vollzahler Id ist nur bei Beitragsgruppen der Art Familienangehöriger erlaubt: "
            + zahlerId);
      }
    }

    private ArtBeitragsart beitragsart(int zeile, String bezeichnung)
        throws ApplicationException, RemoteException
    {
      ArtBeitragsart art = beitragsarten.get(bezeichnung);
      if (art != null)
      {
        return art;
      }
      DBIterator<Beitragsgruppe> it = Einstellungen.getDBService()
          .createList(Beitragsgruppe.class);
      it.addFilter("bezeichnung = ?", bezeichnung);
      it.addFilter("IFNULL(sekundaer, 0) IS FALSE");
      if (!it.hasNext())
      {
        throw new ApplicationException("Zeile " + zeile
            + ": Beitragsgruppe nicht gefunden: " + bezeichnung);
      }
      Beitragsgruppe bg = (Beitragsgruppe) it.next();
      if (it.hasNext())
      {
        throw new ApplicationException("Beitragsgruppe mit dem Namen "
            + bezeichnung + " ist mehrfach vorhanden");
      }
      art = bg.getBeitragsArt();
      beitragsarten.put(bezeichnung, art);
      return art;
    }

    /**
     * Liefert die voll_zahlerid der aktuellen Zeile oder null, wenn die Spalte
     * fehlt oder leer ist. Bei negativer voll_zahlerid ersetzen wir sie durch
     * die echte Id des Mitglieds, das aus der Datei schon gespeichert wurde.
     */
    String getVollzahlerId() throws SQLException, ApplicationException
    {
      int zeile = results.getRow() + 1;
      String zahlerId = zelle(Spalte.VOLL_ZAHLERID.getName());
      if (zahlerId == null)
      {
        return null;
      }
      try
      {
        Integer integerId = Integer.parseInt(zahlerId);
        if (integerId < 0)
        {
          // Es wird ein Eintrag in der Import Datei adressiert. Wir holen uns
          // die echte id
          String alteId = zahlerId;
          zahlerId = lokaleIds.get(integerId);
          if (zahlerId == null)
          {
            throw new ApplicationException("Zeile " + zeile
                + ": Vollzahler für Id " + alteId + " nicht gefunden.");
          }
        }
      }
      catch (NumberFormatException ignore)
      {
        throw new ApplicationException("Zeile " + zeile + " : Vollzahler Id "
            + zahlerId + " ist keine gültige Integer Zahl.");
      }
      return zahlerId;
    }
  }

  /**
   * Ergänzt ein zweistelliges Jahr passend zur Spalte, zum Beispiel liegt ein
   * Geburtsdatum nie in der Zukunft.
   */
  private static String ergaenzeJahr(String wert, String spalte)
  {
    if (spalte.equals(Spalte.GEBURTSDATUM.getName())
        || spalte.equals(Spalte.MANDATDATUM.getName())
        || spalte.equals(Spalte.STERBETAG.getName()))
    {
      return Datum.ergaenzeJahr(wert, 0);
    }
    if (spalte.equals(Spalte.EINTRITT.getName()))
    {
      return Datum.ergaenzeJahr(wert, 1);
    }
    return Datum.ergaenzeJahr(wert, 20);
  }

  /**
   * Liest ein Datum, das kein Pflichtfeld ist. Ist es ungültig, steht eine
   * Warnung im Protokoll und das Ergebnis ist null.
   */
  private static Date datumOderWarnung(String wert, String spalte, int zeile,
      ProgressMonitor monitor)
  {
    try
    {
      return parseDatum(wert, spalte, zeile, monitor);
    }
    catch (ApplicationException e)
    {
      monitor.log("Warnung: Zeile " + zeile + ": " + spalte + " \"" + wert
          + "\" ist kein gültiges Datum und wird nicht übernommen");
      return null;
    }
  }

  /** Liest ein Datum. Ein ergänztes Jahr steht als Hinweis im Protokoll. */
  private static Date parseDatum(String wert, String spalte, int zeile,
      ProgressMonitor monitor) throws ApplicationException
  {
    try
    {
      String ergaenzt = ergaenzeJahr(wert, spalte);
      Date datum = Datum.toDateStrict(ergaenzt);
      if (!ergaenzt.equals(wert))
      {
        monitor.log("Hinweis: Zeile " + zeile + ": " + spalte + " " + wert
            + " wird als " + ergaenzt + " übernommen");
      }
      return datum;
    }
    catch (ParseException e)
    {
      throw new ApplicationException("Zeile " + zeile
          + ": Ungültiges Datumsformat für " + spalte + ": " + wert);
    }
  }

  @Override
  public String getName()
  {
    return "CSV Mitglieder Import";
  }

  @Override
  public IOFormat[] getIOFormats(Class<?> objectType)
  {
    if (objectType != Mitglied.class)
    {
      return null;
    }
    IOFormat f = new IOFormat()
    {

      @Override
      public String getName()
      {
        return MitgliederImport.this.getName();
      }

      /**
       * @see de.willuhn.jameica.hbci.io.IOFormat#getFileExtensions()
       */
      @Override
      public String[] getFileExtensions()
      {
        return new String[] { "*.csv" };
      }
    };
    return new IOFormat[] { f };
  }
}
