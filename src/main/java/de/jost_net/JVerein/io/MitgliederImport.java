package de.jost_net.JVerein.io;

import java.io.File;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.rmi.RemoteException;
import java.sql.SQLException;
import java.text.ParseException;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.mail.internet.AddressException;

import de.jost_net.JVerein.Einstellungen;
import de.jost_net.JVerein.Einstellungen.Property;
import de.jost_net.JVerein.gui.dialogs.BeitragsgruppenAnlegenDialog;
import de.jost_net.JVerein.gui.dialogs.BeitragsgruppenAnlegenDialog.NeueGruppe;
import de.jost_net.JVerein.gui.dialogs.ImportMeldungenDialog;
import de.jost_net.JVerein.gui.dialogs.ImportTrefferDialog;
import de.jost_net.JVerein.gui.dialogs.ImportTrefferDialog.Auswahl;
import de.jost_net.JVerein.io.Adressbuch.Adressaufbereitung;
import de.jost_net.JVerein.keys.ArtBeitragsart;
import de.jost_net.JVerein.keys.Beitragsmodel;
import de.jost_net.JVerein.keys.Datentyp;
import de.jost_net.JVerein.keys.Schreibschutz;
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
import de.jost_net.JVerein.util.EncodingErkennung;
import de.jost_net.JVerein.DBTools.DBTransaction;
import de.jost_net.OBanToo.SEPA.IBAN;
import de.jost_net.OBanToo.SEPA.SEPAException;
import de.willuhn.datasource.rmi.DBIterator;
import de.willuhn.datasource.rmi.ObjectNotFoundException;
import de.willuhn.jameica.gui.dialogs.YesNoDialog;
import de.willuhn.jameica.system.OperationCanceledException;
import de.willuhn.logging.Logger;
import de.willuhn.util.ApplicationException;
import de.willuhn.util.ProgressMonitor;

public class MitgliederImport implements Importer
{
  @Override
  public void doImport(Object context, IOFormat format, File file,
      String encoding, ProgressMonitor monitor) throws Exception
  {
    // Für unerwartete Fehler, damit auch sie eine Zeile nennen
    int anz = 0;
    try
    {
      CsvTabelle results = pruefeDatei(file, encoding, monitor);

      try
      {
        results.findColumn(Spalte.ID.getName());
        boolean showDialog = false;
        String id = null;
        Integer intId = null;
        while (results.next())
        {
          if (results.istIdErgaenzt())
          {
            // Danach wurde schon bei der Prüfung der Datei gefragt
            continue;
          }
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
              throw new ApplicationException("Zeile " + results.getRow()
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

      List<NeueGruppe> neueGruppen = frageFehlendeBeitragsgruppen(results);

      /* Zusatzfelder ermitteln und in Liste ablegen */
      DBIterator<Felddefinition> felddefinitionIt = Einstellungen.getDBService()
          .createList(Felddefinition.class);
      LinkedList<Felddefinition> zusfeldList = new LinkedList<>();
      for (int i = 0; i < felddefinitionIt.size(); i++)
      {
        try
        {
          Felddefinition f = (Felddefinition) felddefinitionIt.next();
          results.findColumn("zusatzfeld_" + f.getName());
          zusfeldList.add(f);
        }
        catch (SQLException e)
        {
          // Feld nicht vorhanden
        }
      }

      /* Eigenschaften ermitteln und in Liste ablegen */
      DBIterator<Eigenschaft> eigenschaftenIt = Einstellungen.getDBService()
          .createList(Eigenschaft.class);
      LinkedList<Eigenschaft> eigenschaftList = new LinkedList<>();
      for (int i = 0; i < eigenschaftenIt.size(); i++)
      {
        try
        {
          Eigenschaft e = (Eigenschaft) eigenschaftenIt.next();
          results.findColumn("eigenschaft_" + e.getBezeichnung());
          eigenschaftList.add(e);
        }
        catch (SQLException e)
        {
          // Eigenschaft nicht vorhanden
        }
      }

      /* Sekundaere Beitragsgruppen ermitteln und in Liste ablegen */
      DBIterator<Beitragsgruppe> beitragsgruppenIt = Einstellungen
          .getDBService().createList(Beitragsgruppe.class);
      LinkedList<Beitragsgruppe> sekundaerList = new LinkedList<>();
      for (int i = 0; i < beitragsgruppenIt.size(); i++)
      {
        try
        {
          Beitragsgruppe bg = (Beitragsgruppe) beitragsgruppenIt.next();
          results.findColumn("sekundaer_" + bg.getBezeichnung());
          sekundaerList.add(bg);
        }
        catch (SQLException e)
        {
          // Sekundaere Beitragsgruppe nicht vorhanden
        }
      }

      DBTransaction.starten();
      for (NeueGruppe neu : neueGruppen)
      {
        neu.gruppe().store();
        monitor.log("Beitragsgruppe angelegt: "
            + neu.gruppe().getBezeichnung());
      }
      // Zeilen mit voll_zahlerid werden erst im zweiten Durchlauf
      // verarbeitet, damit der Vollzahler unabhängig von der Reihenfolge in der
      // Datei bereits gespeichert ist.
      ZeilenDurchlauf durchlauf = new ZeilenDurchlauf(results);
      int verarbeitet = 0;
      while (durchlauf.next())
      {
        anz = results.getRow();
        verarbeitet++;
        monitor.setPercentComplete(verarbeitet * 100 / durchlauf.size());

        String id = null;
        String tmpId = null;
        Integer integerId = null;
        try
        {
          tmpId = Spalte.ID.getString(results);
        }
        catch (SQLException ignore)
        {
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
        try
        {
          String mitgliedstyp = Spalte.ADRESSTYP.getString(results);
          if (mitgliedstyp != null && mitgliedstyp.length() != 0)
          {
            try
            {
              Mitgliedstyp mt = (Mitgliedstyp) Einstellungen.getDBService()
                  .createObject(Mitgliedstyp.class, mitgliedstyp);
              m.setMitgliedstyp(Long.valueOf(mt.getID()));
            }
            catch (ObjectNotFoundException e)
            {
              throw new ApplicationException("Zeile " + anz
                  + ": Adresstyp nicht vorhanden: " + mitgliedstyp);
            }
          }
          else
            m.setMitgliedstyp(Long.valueOf(Mitgliedstyp.MITGLIED));
        }
        catch (SQLException e)
        {
          if (id == null)
          {
            // Wenn Adresstyp nicht vorhanden speichern wir es als Mitglied
            m.setMitgliedstyp(Long.valueOf(Mitgliedstyp.MITGLIED));
          }
        }

        try
        {
          String personenart = Spalte.PERSONENART.getString(results);
          if (personenart != null && personenart.length() != 0)
          {
            m.setPersonenart(personenart);
          }
          else
            m.setPersonenart("N");
        }
        catch (SQLException e)
        {
          if (id == null)
          {
            // Wenn Personenart nicht vorhanden speichern wir es als natürliche
            // Person
            m.setPersonenart("N");
          }
        }

        try
        {
          String adressierungszusatz = Spalte.ADRESSIERUNGSZUSATZ
              .getString(results);
          m.setAdressierungszusatz(adressierungszusatz);
        }
        catch (SQLException e)
        {
          if (id == null)
          {
            // Optionaler parameter, ignorieren wir
            m.setAdressierungszusatz("");
          }
        }

        if (m.getMitgliedstyp().getID().equals(Mitgliedstyp.MITGLIED))
        {
          try
          {
            String eintritt = Spalte.EINTRITT.getString(results);
            if (eintritt != null && eintritt.length() != 0)
            {
              m.setEintritt(parseDatum(eintritt, Spalte.EINTRITT.getName(), anz,
                  monitor));
            }
            else if ((Boolean) Einstellungen
                .getEinstellung(Property.EINTRITTSDATUMPFLICHT))
            {
              throw new ApplicationException(
                  "Zeile " + anz + ": Mitglied muss ein Eintrittsdatum haben!"
                      + Spalte.EINTRITT.getHinweis());
            }

          }
          catch (SQLException e)
          {
            if (id == null && (Boolean) Einstellungen
                .getEinstellung(Property.EINTRITTSDATUMPFLICHT))
            {
              throw spalteFehlt("Mitglied muss ein Eintrittsdatum haben!",
                  Spalte.EINTRITT);
            }
          }
        }

        try
        {
          String austritt = Spalte.AUSTRITT.getString(results);
          if (austritt != null && austritt.length() != 0)
          {
            Date austrittsdatum = parseDatum(austritt,
                Spalte.AUSTRITT.getName(), anz, monitor);
            if (m.getEintritt() != null
                && austrittsdatum.before(m.getEintritt()))
              throw new ApplicationException(
                  "Zeile " + anz + ": Austritt kann nicht vor Eintritt liegen");
            m.setAustritt(austrittsdatum);
          }
        }
        catch (SQLException e)
        {
          // Optionaler parameter, ignorieren wir
        }

        try
        {
          String anrede = Spalte.ANREDE.getString(results);
          m.setAnrede(anrede);
        }
        catch (SQLException e)
        {
          if (id == null)
          {
            // Optionaler parameter, ignorieren wir
            m.setAnrede("");
          }
        }

        try
        {
          // Beitragsgruppe nur bei Mitgliedern möglich
          if (m.getMitgliedstyp().getID().equals(Mitgliedstyp.MITGLIED))
          {
            String beitragsgruppe = Spalte.BEITRAGSGRUPPE.getString(results);
            DBIterator<Beitragsgruppe> it = Einstellungen.getDBService()
                .createList(Beitragsgruppe.class);
            it.addFilter("bezeichnung = ?", beitragsgruppe);
            it.addFilter("IFNULL(sekundaer, 0) IS FALSE");
            if (!it.hasNext())
              throw new ApplicationException("Zeile " + anz
                  + ": Beitragsgruppe nicht gefunden: " + beitragsgruppe);
            Beitragsgruppe bg = (Beitragsgruppe) it.next();
            if (it.hasNext())
              throw new ApplicationException("Beitragsgruppe mit dem Namen "
                  + beitragsgruppe + " ist mehrfach vorhanden");
            m.setBeitragsgruppe(bg);
            if (bg.getBeitragsArt() != ArtBeitragsart.FAMILIE_ANGEHOERIGER)
            {
              m.setVollZahlerID(null);
            }
          }
        }
        catch (SQLException e)
        {
          if (id == null)
          {
            throw spalteFehlt("Beitragsgruppe fehlt.", Spalte.BEITRAGSGRUPPE);
          }
        }

        // Vollzahler nur bei Mitgliedern und Beitragsgruppe
        // Familenangehörigen möglich
        if (m.getMitgliedstyp().getID().equals(Mitgliedstyp.MITGLIED)
            && m.getBeitragsgruppe()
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
            if (id == null)
            {
              throw new ApplicationException(
                  "Zeile " + anz + ": Für diese Beitragsgruppe wird die ID des "
                      + "Vollzahlers in der Spalte voll_zahlerid gebraucht.");
            }
          }
        }

        try
        {
          if ((Boolean) Einstellungen
              .getEinstellung(Property.INDIVIDUELLEBEITRAEGE))
          {
            String individuellerBeitrag = Spalte.INDIVIDUELLERBEITRAG
                .getString(results);
            if (individuellerBeitrag != null && !individuellerBeitrag.isBlank())
            {
              individuellerBeitrag = individuellerBeitrag.replace(",", ".");
              m.setIndividuellerBeitrag(new BigDecimal(individuellerBeitrag)
                  .setScale(2, RoundingMode.HALF_UP));
            }
            else
            {
              m.setIndividuellerBeitrag(null);
            }
          }
        }
        catch (SQLException e)
        {
          // Optionaler parameter, ignorieren wir
        }

        try
        {
          String zahlungsweg = Spalte.ZAHLUNGSWEG.getString(results);
          if (zahlungsweg != null && zahlungsweg.length() != 0)
          {
            if (Zahlungsweg.get(ganzzahl(zahlungsweg,
                Spalte.ZAHLUNGSWEG.getName(), anz)) == null)
            {
              throw new ApplicationException(
                  "Zeile " + anz + ": Zahlungsweg ungültig: " + zahlungsweg);
            }
            m.setZahlungsweg(Integer.parseInt(zahlungsweg));
          }
          else
          {
            m.setZahlungsweg(
                (Integer) Einstellungen.getEinstellung(Property.ZAHLUNGSWEG));
          }
        }
        catch (SQLException e)
        {
          if (id == null)
          {
            // Wenn nicht vorhanden Standartwert aus Einstellungen nehmen
            m.setZahlungsweg(
                (Integer) Einstellungen.getEinstellung(Property.ZAHLUNGSWEG));
          }
        }

        try
        {
          if ((Integer) Einstellungen.getEinstellung(
              Property.BEITRAGSMODEL) == Beitragsmodel.MONATLICH12631.getKey())
          {
            String zahlungsrhythmus = Spalte.ZAHLUNGSRHYTHMUS
                .getString(results);
            if (zahlungsrhythmus != null && zahlungsrhythmus.length() != 0)
            {
              try
              {
                if (Zahlungsrhythmus
                    .get(Integer.parseInt(zahlungsrhythmus)) == null)
                  throw new ApplicationException("Zeile " + anz
                      + ": Ungültiger Zahlungsrythmus: " + zahlungsrhythmus);
                m.setZahlungsrhythmus(Integer.parseInt(zahlungsrhythmus));
              }
              catch (NumberFormatException e)
              {
                // Eventuell ist es der Text statt der Nummer
                boolean found = false;
                for (Zahlungsrhythmus z : Zahlungsrhythmus.getArray())
                {
                  if (z.getText().toLowerCase()
                      .equals(zahlungsrhythmus.toLowerCase()))
                  {
                    m.setZahlungsrhythmus(z.getKey());
                    found = true;
                  }
                }
                if (!found)
                  throw new ApplicationException("Zeile " + anz
                      + ": Ungültiger Zahlungsrythmus: " + zahlungsrhythmus);
              }
            }
            else
            {
              m.setZahlungsrhythmus((Integer) Einstellungen
                  .getEinstellung(Property.ZAHLUNGSRHYTMUS));
            }
          }
          else
            m.setZahlungsrhythmus((Integer) Einstellungen
                .getEinstellung(Property.ZAHLUNGSRHYTMUS));
        }
        catch (SQLException e)
        {
          if (id == null)
          {
            // wenn nicht den Wert aus den Properties als default nehmen
            m.setZahlungsrhythmus((Integer) Einstellungen
                .getEinstellung(Property.ZAHLUNGSRHYTMUS));
          }
        }

        try
        {
          if ((Integer) Einstellungen.getEinstellung(
              Property.BEITRAGSMODEL) == Beitragsmodel.FLEXIBEL.getKey())
          {
            String zahlungstermin = Spalte.ZAHLUNGSTERMIN.getString(results);
            if (zahlungstermin != null && zahlungstermin.length() != 0)
            {
              if (Zahlungstermin.getByKey(ganzzahl(zahlungstermin,
                  Spalte.ZAHLUNGSTERMIN.getName(), anz)) == null)
              {
                throw new ApplicationException("Zeile " + anz
                    + ": Ungültiger Zahlungstermin: " + zahlungstermin);
              }
              m.setZahlungstermin(Integer.parseInt(zahlungstermin));
            }
            else
            {
              m.setZahlungstermin(Zahlungstermin.MONATLICH.getKey());
            }
          }
        }
        catch (SQLException e)
        {
          if (id == null)
          {
            // wenn nicht vorhanden Monatlich als default nehmen
            m.setZahlungstermin(Zahlungstermin.MONATLICH.getKey());
          }
        }

        try
        {
          String mandatdatum = Spalte.MANDATDATUM.getString(results);
          if (mandatdatum != null && mandatdatum.length() != 0)
          {
            m.setMandatDatum(parseDatum(mandatdatum,
                Spalte.MANDATDATUM.getName(), anz, monitor));
          }
          else if (m.getZahlungsweg() == Zahlungsweg.BASISLASTSCHRIFT)
          {
            throw new ApplicationException("Zeile " + anz
                + ": Mandatdatum fehlt" + Spalte.MANDATDATUM.getHinweis());
          }
        }
        catch (SQLException e)
        {
          // Nur bei Zahlungsweg Lastschrift pflicht
          if (id == null && m.getZahlungsweg() == Zahlungsweg.BASISLASTSCHRIFT)
          {
            throw spalteFehlt("Mandatdatum fehlt.", Spalte.MANDATDATUM);
          }
        }

        try
        {
          String mandatversion = Spalte.MANDATVERSION.getString(results);
          if (mandatversion != null && mandatversion.length() != 0)
          {
            m.setMandatVersion(
                ganzzahl(mandatversion, Spalte.MANDATVERSION.getName(), anz));
          }
          else
          {
            m.setMandatVersion(0);
          }
        }
        catch (SQLException e)
        {
          if (id == null)
          {
            m.setMandatVersion(0);
          }
        }

        if ((Integer) Einstellungen.getEinstellung(
            Property.SEPAMANDATIDSOURCE) == SepaMandatIdSource.INDIVIDUELL
            || ((Integer) Einstellungen.getEinstellung(
                Property.SEPAMANDATIDSOURCE) == SepaMandatIdSource.EXTERNE_MITGLIEDSNUMMER)
                && !m.getMitgliedstyp().getID().equals(Mitgliedstyp.MITGLIED))
        {
          try
          {
            String mandatid = Spalte.MANDATID.getString(results);
            if (mandatid != null && mandatid.length() != 0)
            {
              m.setMandatID(mandatid);
            }
            else if (m.getZahlungsweg() == Zahlungsweg.BASISLASTSCHRIFT)
            {
              throw new ApplicationException("Zeile " + anz + ": MandatId fehlt"
                  + Spalte.MANDATID.getHinweis());
            }
          }
          catch (SQLException e)
          {
            // Nur bei Zahlungsweg Lastschrift pflicht
            if (id == null
                && m.getZahlungsweg() == Zahlungsweg.BASISLASTSCHRIFT)
            {
              throw spalteFehlt("MandatId fehlt.", Spalte.MANDATID);
            }
          }
        }

        try
        {
          String iban = Spalte.IBAN.getString(results);
          if (iban != null && iban.length() != 0)
          {
            try
            {
              IBAN i = new IBAN(iban.toUpperCase());
              m.setIban(i.getIBAN());
            }
            catch (SEPAException e)
            {
              if (e.getFehler() == SEPAException.Fehler.UNGUELTIGES_LAND)
              {
                throw new ApplicationException("Zeile " + anz
                    + ": IBAN Ungültiges Land: " + e.getMessage());
              }
              else
              {
                throw new ApplicationException(
                    "Zeile " + anz + ": " + e.getMessage());
              }
            }
          }
          else if (m.getZahlungsweg() == Zahlungsweg.BASISLASTSCHRIFT)
          {
            throw new ApplicationException(
                "Zeile " + anz + ": IBAN fehlt" + Spalte.IBAN.getHinweis());
          }
        }
        catch (SQLException e)
        {
          if (id == null)
          {
            m.setIban("");
            if (m.getZahlungsweg() == Zahlungsweg.BASISLASTSCHRIFT)
            {
              throw spalteFehlt("IBAN fehlt.", Spalte.IBAN);
            }
          }
        }

        try
        {
          String bic = Spalte.BIC.getString(results);
          if (bic != null && bic.length() != 0)
          {
            m.setBic(bic);
          }
          else
          {
            if (m.getBic().isEmpty() && m.getIban() != null
                && m.getIban().length() > 0)
            {
              IBAN i = new IBAN(m.getIban());
              m.setBic(i.getBIC());
            }
          }
        }
        catch (SQLException e)
        {
          // Optionaler Parameter
          if (id == null)
          {
            m.setBic("");
            if (m.getBic().isEmpty() && m.getIban() != null
                && m.getIban().length() != 0)
            {
              IBAN i = new IBAN(m.getIban());
              m.setBic(i.getBIC());
            }
          }
        }

        try
        {
          String email = Spalte.EMAIL.getString(results);
          if (email != null && email.length() != 0)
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
            m.setEmail(email);
          }
        }
        catch (SQLException e)
        {
          if (id == null)
          {
            // Optionaler Parameter
            m.setEmail("");
          }
        }

        if ((Boolean) Einstellungen
            .getEinstellung(Property.EXTERNEMITGLIEDSNUMMER)
            && m.getMitgliedstyp().getID().equals(Mitgliedstyp.MITGLIED))
        {
          try
          {
            String externemitgliedsnummer = Spalte.EXTERNEMITGLIEDSNUMMER
                .getString(results);
            if (externemitgliedsnummer != null
                && externemitgliedsnummer.length() != 0)
            {
              m.setExterneMitgliedsnummer(externemitgliedsnummer);
            }
            else
            {
              throw new ApplicationException(
                  "Zeile " + anz + ": Externe Mitgliedsnummer fehlt"
                      + Spalte.EXTERNEMITGLIEDSNUMMER.getHinweis());
            }
          }
          catch (SQLException e)
          {
            throw spalteFehlt("Externe Mitgliedsnummer fehlt.",
                Spalte.EXTERNEMITGLIEDSNUMMER);
          }
        }
        else
        {
          if (id == null)
          {
            m.setExterneMitgliedsnummer(null);
          }
        }

        try
        {
          String geburtsdatum = Spalte.GEBURTSDATUM.getString(results);
          if (geburtsdatum != null && geburtsdatum.length() != 0)
          {
            Date geburt = parseDatum(geburtsdatum,
                Spalte.GEBURTSDATUM.getName(), anz, monitor);
            if (geburt.after(new Date()))
            {
              throw new ApplicationException(
                  "Zeile " + anz + ": Geburtsdatum liegt in der Zukunft");
            }
            m.setGeburtsdatum(geburt);
          }
          else if (((Boolean) Einstellungen
              .getEinstellung(Property.GEBURTSDATUMPFLICHT)
              && m.getPersonenart().equalsIgnoreCase("n")
              && m.getMitgliedstyp().getID().equals(Mitgliedstyp.MITGLIED))
              || ((Boolean) Einstellungen
                  .getEinstellung(Property.NICHTMITGLIEDGEBURTSDATUMPFLICHT)
                  && m.getPersonenart().equalsIgnoreCase("n") && !m
                      .getMitgliedstyp().getID().equals(Mitgliedstyp.MITGLIED)))
          {
            throw new ApplicationException("Zeile " + anz
                + ": Geburtsdatum fehlt" + Spalte.GEBURTSDATUM.getHinweis());
          }
        }
        catch (SQLException e)
        {
          if (id == null
              && ((Boolean) Einstellungen
                  .getEinstellung(Property.GEBURTSDATUMPFLICHT)
                  && m.getPersonenart().equalsIgnoreCase("n")
                  && m.getMitgliedstyp().getID().equals(Mitgliedstyp.MITGLIED))
              || ((Boolean) Einstellungen
                  .getEinstellung(Property.NICHTMITGLIEDGEBURTSDATUMPFLICHT)
                  && m.getPersonenart().equalsIgnoreCase("n") && !m
                      .getMitgliedstyp().getID().equals(Mitgliedstyp.MITGLIED)))
          {
            throw spalteFehlt("Geburtsdatum fehlt.", Spalte.GEBURTSDATUM);
          }
        }

        try
        {
          String geschlecht = Spalte.GESCHLECHT.getString(results);
          if (geschlecht != null && geschlecht.length() != 0)
          {
            if (!geschlecht.toLowerCase().equals("m")
                && !geschlecht.toLowerCase().equals("w")
                && !geschlecht.toLowerCase().equals("o"))
              throw new ApplicationException(
                  "Zeile " + anz + ": Ungültiges Geschlecht: " + geschlecht);
            m.setGeschlecht(geschlecht.toLowerCase());
          }
          else
            m.setGeschlecht("o");
        }
        catch (SQLException e)
        {
          if (id == null)
          {
            m.setGeschlecht("o");
          }
        }

        try
        {
          String ktoiname = Spalte.KONTOINHABER.getString(results);
          if (ktoiname != null && ktoiname.length() != 0)
          {
            m.setKontoinhaber(ktoiname);
          }
        }
        catch (SQLException e)
        {
          if (id == null)
          {
            // Optionaler Parameter
            m.setKontoinhaber("");
          }
        }

        try
        {
          String kuendigung = Spalte.KUENDIGUNG.getString(results);
          if (kuendigung != null && kuendigung.length() != 0)
          {
            Date datum = datumOderWarnung(kuendigung,
                Spalte.KUENDIGUNG.getName(), anz, monitor);
            if (datum != null)
            {
              m.setKuendigung(datum);
            }
          }
        }
        catch (SQLException e)
        {
          // Optionaler Parameter
        }

        try
        {
          String sterbetag = Spalte.STERBETAG.getString(results);
          if (sterbetag != null && sterbetag.length() != 0)
          {
            Date datum = datumOderWarnung(sterbetag, Spalte.STERBETAG.getName(),
                anz, monitor);
            if (datum != null)
            {
              m.setSterbetag(datum);
            }
          }
        }
        catch (SQLException e)
        {
          // Optionaler Parameter
        }

        try
        {
          String name = Spalte.NAME.getString(results);
          if (name != null && name.length() != 0)
          {
            m.setName(name);
          }
          else
          {
            throw new ApplicationException(
                "Zeile " + anz + ": Name fehlt" + Spalte.NAME.getHinweis());
          }
        }
        catch (SQLException e)
        {
          if (id == null)
          {
            throw spalteFehlt("Name fehlt.", Spalte.NAME);
          }
        }

        try
        {
          String ort = Spalte.ORT.getString(results);
          m.setOrt(ort);
        }
        catch (SQLException e)
        {
          if (id == null)
          {
            // Optionaler Parameter
            m.setOrt("");
          }
        }

        try
        {
          String plz = Spalte.PLZ.getString(results);
          m.setPlz(plz);
        }
        catch (SQLException e)
        {
          if (id == null)
          {
            // Optionaler Parameter
            m.setPlz("");
          }
        }

        try
        {
          String staat = Spalte.STAAT.getString(results);
          if (staat != null && staat.length() != 0)
          {
            if (Staat.getByKey(staat.toUpperCase()) != null)
            {
              m.setStaat(staat.toUpperCase());
            }
            else if (Staat.getByText(staat.toUpperCase()) != null)
            {
              m.setStaat(Staat.getByText(staat.toUpperCase()).getKey());
            }
            else
            {
              throw new ApplicationException(
                  "Zeile " + anz + ": Staat nicht erkannt: " + staat);
            }
          }
        }
        catch (SQLException e)
        {
          if (id == null)
          {
            // Optionaler Parameter
            m.setStaat("");
          }
        }

        try
        {
          String strasse = Spalte.STRASSE.getString(results);
          m.setStrasse(strasse);
        }
        catch (SQLException e)
        {
          if (id == null)
          {
            // Optionaler Parameter
            m.setStrasse("");
          }
        }

        try
        {
          String telefondienstlich = Spalte.TELEFONDIENSTLICH
              .getString(results);
          if (telefondienstlich != null && telefondienstlich.length() != 0)
          {
            m.setTelefondienstlich(telefondienstlich);
          }
        }
        catch (SQLException e)
        {
          if (id == null)
          {
            // Optionaler Parameter
            m.setTelefondienstlich("");
          }
        }

        try
        {
          String telefonprivat = Spalte.TELEFONPRIVAT.getString(results);
          if (telefonprivat != null && telefonprivat.length() != 0)
          {
            m.setTelefonprivat(telefonprivat);
          }
        }
        catch (SQLException e)
        {
          if (id == null)
          {
            // Optionaler Parameter
            m.setTelefonprivat("");
          }
        }

        try
        {
          String handy = Spalte.HANDY.getString(results);
          if (handy != null && handy.length() != 0)
          {
            m.setHandy(handy);
          }
        }
        catch (SQLException e)
        {
          if (id == null)
          {
            // Optionaler Parameter
            m.setHandy("");
          }
        }

        try
        {
          String titel = Spalte.TITEL.getString(results);
          if (titel != null && titel.length() != 0)
          {
            m.setTitel(titel);
          }
        }
        catch (SQLException e)
        {
          if (id == null)
          {
            // Optionaler Parameter
            m.setTitel("");
          }
        }

        try
        {
          String vermerk1 = Spalte.VERMERK1.getString(results);
          if (vermerk1 != null && vermerk1.length() != 0)
          {
            m.setVermerk1(vermerk1);
          }
        }
        catch (SQLException e)
        {
          if (id == null)
          {
            // Optionaler Parameter
            m.setVermerk1("");
          }
        }

        try
        {
          String vermerk2 = Spalte.VERMERK2.getString(results);
          if (vermerk2 != null && vermerk2.length() != 0)
          {
            m.setVermerk2(vermerk2);
          }
        }
        catch (SQLException e)
        {
          if (id == null)
          {
            // Optionaler Parameter
            m.setVermerk2("");
          }
        }

        try
        {
          String vorname = Spalte.VORNAME.getString(results);
          if (vorname != null && vorname.length() != 0)
          {
            m.setVorname(vorname);
          }
          else if (m.getPersonenart().equalsIgnoreCase("n"))
          {
            throw new ApplicationException("Zeile " + anz + ": Vorname fehlt"
                + Spalte.VORNAME.getHinweis());
          }
        }
        catch (SQLException e)
        {
          if (id == null && m.getPersonenart().equalsIgnoreCase("n"))
          {
            throw spalteFehlt("Vorname fehlt.", Spalte.VORNAME);
          }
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
        results.absolute(zeile);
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

      DBTransaction.commit();
      monitor.setPercentComplete(100);
      monitor.setStatusText("Import komplett abgeschlossen.");
    }
    catch (ImportPruefungException e)
    {
      // Vor dem ersten Speichern, es gibt nichts zurückzunehmen
      throw e;
    }
    catch (Exception e)
    {
      DBTransaction.rollback();
      Logger.error("Fehler", e);
      if (!(e instanceof ApplicationException) && anz > 0)
      {
        throw new ApplicationException("Import abgebrochen: Unerwarteter "
            + "Fehler in Zeile " + anz + ": " + e, e);
      }
      // Nicht nur protokollieren, sonst meldet der Dialog einen Erfolg
      throw new ApplicationException("Import abgebrochen: " + e.getMessage(),
          e);
    }
  }

  /**
   * Liest und prüft die Datei, bevor etwas gespeichert wird. Alle Fehler und
   * Hinweise stehen danach im Protokoll.
   */
  private CsvTabelle pruefeDatei(File file, String encoding,
      ProgressMonitor monitor) throws Exception
  {
    String text = CsvTabelle.lies(file, encoding);
    String erkanntesEncoding = EncodingErkennung.erkenne(file);
    CsvTabelle tabelle;
    try
    {
      tabelle = new CsvTabelle(text);
    }
    catch (ApplicationException e)
    {
      ImportMeldung meldung = new ImportMeldung(true, 0, "", "",
          e.getMessage());
      monitor.log(meldung.getArt() + ": " + meldung);
      throw new ImportPruefungException(List.of(meldung));
    }
    String erkannt = CsvTabelle.lies(file, erkanntesEncoding);
    MitgliederImportPruefung pruefung = new MitgliederImportPruefung(tabelle);
    pruefung.pruefeEncoding(text, encoding, erkannt, erkanntesEncoding);
    List<ImportMeldung> meldungen = pruefung.pruefe();

    List<ImportTreffer> treffer = pruefung.getTreffer();
    if (!treffer.isEmpty())
    {
      CsvTabelle mitIds = tabelle.mitIds(treffer.stream()
          .collect(Collectors.toMap(ImportTreffer::zeile, ImportTreffer::id)));
      MitgliederImportPruefung pruefungMitIds = new MitgliederImportPruefung(
          mitIds);
      pruefungMitIds.pruefeEncoding(text, encoding, erkannt,
          erkanntesEncoding);
      List<ImportMeldung> meldungenMitIds = pruefungMitIds.pruefe();
      // Ist die Datei in jedem Fall fehlerhaft, erübrigt sich die Frage
      if (!hatFehler(meldungen) || !hatFehler(meldungenMitIds))
      {
        ImportMeldung ursache = pruefung.getUrsache();
        if (sollenAktualisiertWerden(treffer, ursache))
        {
          monitor.log("Vorhandene Mitglieder, die aktualisiert werden: "
              + treffer.size());
          tabelle = mitIds;
          meldungen = meldungenMitIds;
        }
        else
        {
          monitor.log("Vorhandene Mitglieder, die doppelt angelegt werden: "
              + treffer.size());
          // Das stand schon in der Frage
          meldungen.remove(ursache);
        }
      }
    }
    for (ImportMeldung meldung : meldungen)
    {
      monitor.log(meldung.getArt() + ": " + meldung);
    }
    if (hatFehler(meldungen))
    {
      throw new ImportPruefungException(meldungen);
    }
    if (!meldungen.isEmpty() && !trotzdemImportieren(meldungen))
    {
      throw new ApplicationException(
          "Nach den Hinweisen zur Datei wurde nicht weitergemacht");
    }
    return tabelle;
  }

  private static boolean hatFehler(List<ImportMeldung> meldungen)
  {
    return meldungen.stream().anyMatch(ImportMeldung::fehler);
  }

  private static boolean sollenAktualisiertWerden(List<ImportTreffer> treffer,
      ImportMeldung ursache) throws Exception
  {
    Auswahl auswahl;
    try
    {
      auswahl = new ImportTrefferDialog(treffer, ursache.text()).open();
    }
    catch (OperationCanceledException e)
    {
      // Mit Escape geschlossen
      auswahl = Auswahl.ABBRECHEN;
    }
    if (auswahl == Auswahl.ABBRECHEN)
    {
      throw new ApplicationException("Es gibt Mitglieder in der Datei schon, "
          + "aber ohne ihre ID in der Spalte id");
    }
    return auswahl == Auswahl.AKTUALISIEREN;
  }

  private static boolean trotzdemImportieren(List<ImportMeldung> hinweise)
      throws Exception
  {
    try
    {
      return new ImportMeldungenDialog(hinweise).open();
    }
    catch (OperationCanceledException e)
    {
      // Mit Escape geschlossen
      return false;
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

    /** Inhalt der Spalte in der aktuellen Zeile. */
    String getString(CsvTabelle results) throws SQLException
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
   * Sucht vor dem ersten Speichern in allen Zeilen nach Beitragsgruppen, die es
   * noch nicht gibt, und fragt gesammelt nach den Beiträgen dafür.
   *
   * @return die neuen, noch nicht gespeicherten Beitragsgruppen. Leer, wenn
   *         keine fehlt.
   */
  private List<NeueGruppe> frageFehlendeBeitragsgruppen(CsvTabelle results)
      throws Exception
  {
    List<NeueGruppe> neue = new ArrayList<>();
    ZeilenLeser zeile = new ZeilenLeser(results);
    if (!zeile.hatSpalte(Spalte.BEITRAGSGRUPPE.getName()))
    {
      return neue;
    }

    Map<String, List<Integer>> zeilen = new LinkedHashMap<>();
    Set<String> angehoerige = new HashSet<>();
    results.beforeFirst();
    while (results.next())
    {
      String mitgliedstyp = zeile.zelle(Spalte.ADRESSTYP.getName());
      if (mitgliedstyp != null && !mitgliedstyp.equals(Mitgliedstyp.MITGLIED))
      {
        continue;
      }
      String bezeichnung = zeile.zelle(Spalte.BEITRAGSGRUPPE.getName());
      if (bezeichnung == null)
      {
        throw new ApplicationException(
            "Zeile " + results.getRow() + ": Beitragsgruppe fehlt");
      }
      zeilen.computeIfAbsent(bezeichnung, b -> new ArrayList<>())
          .add(results.getRow());
      if (zeile.zelle(Spalte.VOLL_ZAHLERID.getName()) != null)
      {
        angehoerige.add(bezeichnung);
      }
    }
    results.beforeFirst();

    for (Map.Entry<String, List<Integer>> eintrag : zeilen.entrySet())
    {
      String bezeichnung = eintrag.getKey();
      DBIterator<Beitragsgruppe> it = Einstellungen.getDBService()
          .createList(Beitragsgruppe.class);
      it.addFilter("bezeichnung = ?", bezeichnung);
      boolean vorhanden = false;
      boolean sekundaer = false;
      while (it.hasNext())
      {
        if (Boolean.TRUE.equals(it.next().getSekundaer()))
        {
          sekundaer = true;
        }
        else
        {
          vorhanden = true;
        }
      }
      if (vorhanden)
      {
        continue;
      }
      if (sekundaer)
      {
        throw new ApplicationException("Die Beitragsgruppe " + bezeichnung
            + " ist nur als sekundäre Beitragsgruppe vorhanden, verwendet in "
            + MitgliederImportPruefung.zeilen(eintrag.getValue()));
      }
      Beitragsgruppe bg = (Beitragsgruppe) Einstellungen.getDBService()
          .createObject(Beitragsgruppe.class, null);
      bg.setBezeichnung(bezeichnung);
      bg.setSekundaer(false);
      bg.setBeitragsArt(angehoerige.contains(bezeichnung)
          ? ArtBeitragsart.FAMILIE_ANGEHOERIGER.getKey()
          : ArtBeitragsart.NORMAL.getKey());
      bg.setHasAltersstaffel(false);
      bg.setArbeitseinsatzStunden(BigDecimal.ZERO);
      bg.setArbeitseinsatzBetrag(BigDecimal.ZERO);
      neue.add(new NeueGruppe(bg, eintrag.getValue().size()));
    }
    if (neue.isEmpty())
    {
      return neue;
    }

    List<String> namen = new ArrayList<>();
    List<String> stellen = new ArrayList<>();
    for (NeueGruppe neu : neue)
    {
      String name = neu.gruppe().getBezeichnung();
      namen.add(name);
      stellen.add(name + " in "
          + MitgliederImportPruefung.zeilen(zeilen.get(name)));
    }
    String meldung = "Beitragsgruppen nicht gefunden: "
        + String.join(", ", namen) + " (" + String.join("; ", stellen) + ")";
    // Vor der Rückfrage prüfen, damit niemand umsonst Beiträge eingibt
    if (Schreibschutz.aktuell() != Schreibschutz.ALLES_ERLAUBT)
    {
      throw new ApplicationException(meldung + ". Mit dem Schreibschutz \""
          + Schreibschutz.aktuell() + "\" legt der Import keine "
          + "Beitragsgruppen an. Bitte auf einem Rechner ohne Schreibschutz "
          + "anlegen.");
    }
    boolean anlegen;
    try
    {
      anlegen = new BeitragsgruppenAnlegenDialog(neue).open();
    }
    catch (OperationCanceledException e)
    {
      anlegen = false;
    }
    if (!anlegen)
    {
      throw new ApplicationException(meldung);
    }
    return neue;
  }

  /** Liest Zellen der aktuellen Zeile, auch wenn die Spalte fehlt. */
  private static class ZeilenLeser
  {
    private final CsvTabelle results;

    private ZeilenLeser(CsvTabelle results)
    {
      this.results = results;
    }

    private boolean hatSpalte(String spalte)
    {
      return results.hat(spalte);
    }

    /** Inhalt der Zelle, null wenn die Spalte fehlt oder die Zelle leer ist. */
    private String zelle(String spalte) throws SQLException
    {
      if (!hatSpalte(spalte))
      {
        return null;
      }
      String wert = results.getString(spalte);
      return wert.isEmpty() ? null : wert;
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
    private final CsvTabelle results;

    private final ZeilenLeser leser;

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

    ZeilenDurchlauf(CsvTabelle results)
        throws SQLException, ApplicationException, RemoteException
    {
      this.results = results;
      this.leser = new ZeilenLeser(results);
      planen();
    }

    /** Liefert die nächste Zeile in der Reihenfolge der Verarbeitung. */
    boolean next() throws SQLException
    {
      if (position >= reihenfolge.size())
      {
        return false;
      }
      return results.absolute(reihenfolge.get(position++));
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
      return leser.zelle(spalte);
    }

    private void planen()
        throws SQLException, ApplicationException, RemoteException
    {
      List<Integer> ohneVollzahler = new ArrayList<>();
      List<Integer> mitVollzahler = new ArrayList<>();
      results.beforeFirst();
      while (results.next())
      {
        int zeile = results.getRow();
        String zahlerId = zelle(Spalte.VOLL_ZAHLERID.getName());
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
      String mitgliedstyp = zelle(Spalte.ADRESSTYP.getName());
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
      int zeile = results.getRow();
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
  static String ergaenzeJahr(String wert, String spalte)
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
