package radsport;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.rmi.RemoteException;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.swt.widgets.TableItem;

import de.jost_net.JVerein.gui.action.MitgliedDetailAction;
import de.willuhn.jameica.gui.AbstractView;
import de.willuhn.jameica.gui.GUI;
import de.willuhn.jameica.gui.formatter.DateFormatter;
import de.willuhn.jameica.gui.input.LabelInput;
import de.willuhn.jameica.gui.input.SelectInput;
import de.willuhn.jameica.gui.parts.ButtonArea;
import de.willuhn.jameica.gui.parts.TablePart;
import de.willuhn.jameica.gui.util.Color;
import de.willuhn.jameica.gui.util.LabelGroup;
import de.willuhn.util.ApplicationException;
import radsport.Lizenz.Filter;

/** Übersicht aller Lizenzen mit Arbeitslisten für den GF. */
public class LizenzenView extends AbstractView
{
  /** Bleibt beim Wechsel zwischen den Seiten erhalten. */
  private static Filter filter = Filter.ALLE;

  private final DateFormat datum = new SimpleDateFormat("dd.MM.yyyy");

  private List<Lizenz> alle = List.of();

  private TablePart tabelle;

  private LabelInput zahlen;

  @Override
  public void bind() throws Exception
  {
    GUI.getView().setTitle("Lizenzen");
    if (!Lizenz.istEingerichtet())
    {
      zeigeEinrichtung();
      return;
    }

    LabelGroup kopf = new LabelGroup(getParent(), "Übersicht");
    alle = Lizenz.alle();
    zahlen = new LabelInput(Lizenz.zusammenfassung(alle));
    kopf.addLabelPair("Stand", zahlen);
    SelectInput auswahl = new SelectInput(Filter.values(), filter);
    auswahl.addListener(e -> {
      filter = (Filter) auswahl.getValue();
      zeige();
    });
    kopf.addLabelPair("Anzeigen", auswahl);

    tabelle = new TablePart(gefiltert(), x -> bearbeite());
    tabelle.addColumn("Name", "name");
    tabelle.addColumn("Geburtsdatum", "geburtsdatum",
        new DateFormatter(datum));
    tabelle.addColumn("Lizenz", "art");
    tabelle.addColumn("Nummer / UCI-ID", "nummer");
    tabelle.addColumn("Jahr", "jahr");
    tabelle.addColumn("Status", "status");
    tabelle.addColumn("Rückfrage", "frage");
    tabelle.addColumn("Bis", "frist", new DateFormatter(datum));
    tabelle.addColumn("Verbandsportal bestellt", "portal");
    tabelle.addColumn("Papierantrag", "papier");
    tabelle.setRememberColWidths(true);
    tabelle.setRememberOrder(true);
    tabelle.setFormatter(LizenzenView::faerbe);
    tabelle.paint(getParent());

    ButtonArea b = new ButtonArea();
    b.addButton("Lizenz bearbeiten", x -> bearbeite(), null, true,
        "document-open.png");
    b.addButton("Mitglied öffnen", x -> new MitgliedDetailAction()
        .handleAction(gewaehlt().getMitglied()), null, false,
        "user-friends.png");
    b.addButton("Neues Lizenzjahr", Dialoge.aktion(this::neuesJahr), null,
        false, "office-calendar.png");
    b.addButton("Liste speichern (CSV)", Dialoge.aktion(this::speichereListe),
        null, false, "document-save.png");
    b.paint(getParent());
  }

  private void zeigeEinrichtung() throws RemoteException
  {
    LabelGroup g = new LabelGroup(getParent(), "Einrichten");
    g.addText("Die Lizenzdaten stehen in Zusatzfeldern beim Mitglied. Diese "
        + "Felder fehlen noch. Bitte lege sie auf dem Rechner des Kassierers "
        + "an. Der GF bekommt sie mit der nächsten Kopie.", true);
    ButtonArea b = new ButtonArea();
    b.addButton("Lizenzfelder anlegen", Dialoge.aktion(() -> {
      Lizenz.richteEin();
      GUI.startView(LizenzenView.class, null);
    }), null, true, "list-add.png");
    b.paint(getParent());
  }

  private static void faerbe(TableItem zeile)
  {
    Lizenz l = (Lizenz) zeile.getData();
    if (l != null && l.istUeberfaellig())
    {
      zeile.setForeground(Color.ERROR.getSWTColor());
    }
  }

  private void lade() throws RemoteException
  {
    alle = Lizenz.alle();
    zeige();
  }

  private void zeige()
  {
    try
    {
      zahlen.setValue(Lizenz.zusammenfassung(alle));
      tabelle.removeAll();
      for (Lizenz l : gefiltert())
      {
        tabelle.addItem(l);
      }
      tabelle.sort();
    }
    catch (RemoteException e)
    {
      throw new IllegalStateException(e);
    }
  }

  private List<Lizenz> gefiltert()
  {
    return alle.stream().filter(filter::passt).toList();
  }

  private Lizenz gewaehlt() throws ApplicationException
  {
    if (tabelle.getSelection() instanceof Lizenz l)
    {
      return l;
    }
    throw new ApplicationException("Bitte zuerst ein Mitglied auswählen.");
  }

  private void bearbeite() throws ApplicationException
  {
    Lizenz l = gewaehlt();
    Dialoge.aktion(() -> {
      new LizenzDialog(l).open();
      lade();
    }).handleAction(null);
  }

  private void neuesJahr() throws Exception
  {
    int jahr = Lizenz.naechstesJahr();
    List<Lizenz> alt = alle.stream()
        .filter(l -> l.hatLizenz() && !l.getJahr().equals(String.valueOf(jahr)))
        .toList();
    if (alt.isEmpty())
    {
      throw new ApplicationException(
          "Alle Lizenzen stehen schon auf dem Jahr " + jahr + ".");
    }
    List<String> namen = new ArrayList<>();
    for (Lizenz l : alt)
    {
      namen.add(l.getName() + ", " + l.getArt() + ", bisher "
          + (l.getJahr().isEmpty() ? "ohne Jahr" : l.getJahr()));
    }
    Dialoge.bestaetige("Neues Lizenzjahr " + jahr,
        "Diese " + alt.size() + " Lizenzen werden für " + jahr + " auf „"
            + Lizenz.ERWARTET + "“ gesetzt. Rückfragen, Bestellung und "
            + "Papierantrag werden geleert. Lizenzart und Nummer bleiben.",
        namen, "Neues Jahr beginnen");
    for (Lizenz l : alt)
    {
      l.beginneJahr(jahr);
    }
    lade();
  }

  private void speichereListe() throws Exception
  {
    StringBuilder s = new StringBuilder("\uFEFF"); // damit Excel UTF-8 erkennt
    csv(s, "Name", "Geburtsdatum", "Lizenz", "Nummer / UCI-ID", "Jahr",
        "Status", "Rückfrage", "Bis", "Verbandsportal bestellt",
        "Papierantrag");
    for (Lizenz l : gefiltert())
    {
      csv(s, l.getName(),
          l.getGeburtsdatum() == null ? "" : datum.format(l.getGeburtsdatum()),
          l.getArt(), l.getNummer(), l.getJahr(), l.getStatus(), l.getFrage(),
          l.getFrist() == null ? "" : datum.format(l.getFrist()),
          l.getPortal(), l.getPapier());
    }
    Files.writeString(Dialoge.datei(true, "Liste speichern",
        "lizenzen-" + new SimpleDateFormat("yyyy-MM-dd").format(
            new java.util.Date()),
        ".csv").toPath(), s, StandardCharsets.UTF_8);
    GUI.getStatusBar().setSuccessText("Liste gespeichert");
  }

  private static void csv(StringBuilder s, String... werte)
  {
    for (int i = 0; i < werte.length; i++)
    {
      s.append(i == 0 ? "\"" : ";\"").append(werte[i].replace("\"", "\"\""))
          .append('"');
    }
    s.append("\r\n");
  }
}
