package radsport;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.rmi.RemoteException;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.TableItem;

import de.jost_net.JVerein.gui.action.MitgliedDetailAction;
import de.willuhn.jameica.gui.AbstractView;
import de.willuhn.jameica.gui.GUI;
import de.willuhn.jameica.gui.formatter.DateFormatter;
import de.willuhn.jameica.gui.input.LabelInput;
import de.willuhn.jameica.gui.input.SelectInput;
import de.willuhn.jameica.gui.input.TextInput;
import de.willuhn.jameica.gui.parts.ButtonArea;
import de.willuhn.jameica.gui.parts.TablePart;
import de.willuhn.jameica.gui.util.Color;
import de.willuhn.jameica.gui.util.ColumnLayout;
import de.willuhn.jameica.gui.util.LabelGroup;
import de.willuhn.jameica.gui.util.SimpleContainer;
import de.willuhn.logging.Logger;
import de.willuhn.util.ApplicationException;
import radsport.Lizenz.Filter;

/** Übersicht aller Lizenzen mit Arbeitslisten für den GF. */
public class LizenzenView extends AbstractView
{
  /** Bleibt beim Wechsel zwischen den Seiten erhalten. */
  private static Filter filter = Filter.ALLE;

  /** Leer heißt alle, auch bei Art und Klasse. */
  private static String name = "";

  private static String art = "";

  private static String klasse = "";

  /** Null heißt aktueller Stand. */
  private static Integer jahr;

  private final DateFormat datum = new SimpleDateFormat("dd.MM.yyyy");

  /** Alle Lizenzen des gewählten Jahres. */
  private List<Lizenz> alle = List.of();

  private SelectInput klassen;

  private TablePart tabelle;

  private LabelInput zahlen;

  @Override
  public void bind() throws Exception
  {
    GUI.getView().setTitle("Lizenzen");
    Set<Lizenz.Feld> vorhandene = Lizenz.vorhandene(1);
    if (vorhandene.isEmpty())
    {
      zeigeEinrichtung("Die Lizenzdaten stehen in Zusatzfeldern beim Mitglied. "
          + "Diese Felder fehlen noch.");
      return;
    }
    if (vorhandene.size() < Lizenz.Feld.values().length)
    {
      zeigeEinrichtung("Diese Version des Plugins hat neue Felder: "
          + Stream.of(Lizenz.Feld.values())
              .filter(f -> !vorhandene.contains(f)).map(f -> f.label)
              .collect(Collectors.joining(", "))
          + ".");
    }

    LabelGroup kopf = new LabelGroup(getParent(), "Übersicht");
    gleicheMitgliederlisteAb();
    List<Integer> vorhandeneJahre = Lizenz.jahre();
    if (!vorhandeneJahre.contains(jahr))
    {
      jahr = null;
    }
    alle = ladeJahr();
    zahlen = new LabelInput(Lizenz.zusammenfassung(alle));
    kopf.addLabelPair("Stand", zahlen);
    ColumnLayout spalten = new ColumnLayout(kopf.getComposite(), 2);
    zeichneFilter(new SimpleContainer(spalten.getComposite()),
        new SimpleContainer(spalten.getComposite()), vorhandeneJahre);

    tabelle = new TablePart(gefiltert(), x -> bearbeite());
    tabelle.addColumn("Name", "name");
    tabelle.addColumn("Geburtsdatum", "geburtsdatum",
        new DateFormatter(datum));
    tabelle.addColumn("Nummer Landesverband", "verbandsnummer");
    tabelle.addColumn("Lizenz", "art");
    tabelle.addColumn("Klasse / Funktion", "klasse");
    tabelle.addColumn("Nummer / UCI-ID", "nummer");
    tabelle.addColumn("Jahr", "jahr");
    tabelle.addColumn("Status", "status");
    tabelle.addColumn("Rückfrage", "frage");
    tabelle.addColumn("Bis", "frist", new DateFormatter(datum));
    tabelle.addColumn("Verbandsportal bestellt", "portal");
    tabelle.addColumn("Papierantrag", "papier");
    // Leere Tabellen haben zu schmale Spalten, die sollen nicht bleiben
    tabelle.setRememberColWidths(!alle.isEmpty());
    tabelle.setRememberOrder(true);
    tabelle.setFormatter(LizenzenView::faerbe);
    tabelle.paint(getParent());

    ButtonArea b = new ButtonArea();
    b.addButton("Bearbeiten", x -> bearbeite(), null, true,
        "document-open.png");
    b.addButton("Weitere Lizenz", Dialoge.aktion(this::weitere), null, false,
        "list-add.png");
    b.addButton("Mitglied öffnen", x -> new MitgliedDetailAction()
        .handleAction(gewaehlt().getMitglied()), null, false,
        "user-friends.png");
    b.addButton("Neues Lizenzjahr", Dialoge.aktion(this::neuesJahr), null,
        false, "office-calendar.png");
    b.addButton("Liste speichern (CSV)", Dialoge.aktion(this::speichereListe),
        null, false, "document-save.png");
    b.paint(getParent());
  }

  private void zeichneFilter(SimpleContainer links, SimpleContainer rechts,
      List<Integer> vorhandeneJahre) throws RemoteException
  {
    TextInput suche = new TextInput(name);
    suche.setName("Name");
    links.addInput(suche);
    // Das Eingabefeld gibt es erst, wenn es gezeichnet ist
    suche.getControl().addListener(SWT.Modify, e -> {
      name = suche.getValue() == null ? "" : (String) suche.getValue();
      zeige();
    });

    SelectInput auswahl = new SelectInput(Filter.values(), filter);
    auswahl.addListener(e -> {
      filter = (Filter) auswahl.getValue();
      zeige();
    });
    links.addLabelPair("Anzeigen", auswahl);

    SelectInput jahre = new SelectInput(vorhandeneJahre, jahr);
    jahre.setPleaseChoose("Aktueller Stand");
    jahre.addListener(e -> {
      jahr = (Integer) jahre.getValue();
      try
      {
        lade();
        zeigeKlassen();
      }
      catch (RemoteException ex)
      {
        throw new IllegalStateException(ex);
      }
    });
    links.addLabelPair("Lizenzjahr", jahre);

    klassen = new SelectInput(klassen(), klasse);
    klassen.setPleaseChoose("Alle");
    klassen.addListener(e -> {
      klasse = leer(klassen.getValue());
      zeige();
    });
    SelectInput arten = new SelectInput(Lizenz.ARTEN, art);
    arten.setPleaseChoose("Alle");
    arten.addListener(e -> {
      art = leer(arten.getValue());
      zeigeKlassen();
    });
    rechts.addLabelPair("Lizenzart", arten);
    rechts.addLabelPair("Klasse / Funktion", klassen);
  }

  /** Bietet nur Klassen an, die es bei der gewählten Art und dem Jahr gibt. */
  private void zeigeKlassen()
  {
    List<String> liste = klassen();
    if (!liste.contains(klasse))
    {
      klasse = "";
    }
    klassen.setList(liste);
    klassen.setValue(klasse.isEmpty() ? null : klasse);
    zeige();
  }

  private static String leer(Object wert)
  {
    return wert == null ? "" : wert.toString();
  }

  private List<String> klassen()
  {
    return alle.stream().filter(l -> art.isEmpty() || l.getArt().equals(art))
        .map(Lizenz::getKlasse).filter(k -> !k.isEmpty()).distinct().sorted()
        .toList();
  }

  /**
   * Ist die Spalte „Lizenz aktuell“ veraltet, wird sie hier erneuert. Darf
   * dieser Rechner keine Mitglieder ändern, bleibt sie, wie sie ist.
   */
  private static void gleicheMitgliederlisteAb() throws RemoteException
  {
    try
    {
      Lizenz.aktualisiereAlle();
    }
    catch (ApplicationException e)
    {
      Logger.info("Lizenz aktuell nicht abgeglichen: " + e.getMessage());
    }
  }

  private void zeigeEinrichtung(String text) throws RemoteException
  {
    LabelGroup g = new LabelGroup(getParent(), "Einrichten");
    g.addText(text + " Bitte lege sie auf dem Rechner des Kassierers an. Der "
        + "GF bekommt sie mit der nächsten Kopie.", true);
    ButtonArea b = new ButtonArea();
    b.addButton("Lizenzfelder anlegen", Dialoge.aktion(() -> {
      pruefeHauptbestand();
      Lizenz.richteEin(1);
      GUI.startView(LizenzenView.class, null);
    }), null, true, "list-add.png");
    b.paint(getParent());
  }

  /** Neue Felder kann nur der Hauptbestand an die Kopie weitergeben. */
  private static void pruefeHauptbestand() throws Exception
  {
    if (new Austausch().standDerKopie() != null)
    {
      throw new ApplicationException("Hier wird mit einer Kopie gearbeitet. "
          + "Bitte lege die Felder auf dem Rechner des Kassierers an und "
          + "übernimm danach eine neue Kopie.");
    }
  }

  private void weitere() throws Exception
  {
    Lizenz gewaehlt = aenderbar();
    Lizenz neu = gewaehlt.weitere();
    if (neu == null)
    {
      pruefeHauptbestand();
      int platz = Lizenz.plaetze() + 1;
      Dialoge.bestaetige("Weitere Lizenz", "Für eine " + platz
          + ". Lizenz je Mitglied fehlen noch Zusatzfelder. Sie werden "
          + "einmal angelegt und gelten dann für alle Mitglieder. Der GF "
          + "bekommt sie mit der nächsten Kopie.", List.of(),
          "Felder anlegen");
      Lizenz.richteEin(platz);
      neu = gewaehlt.weitere();
    }
    new LizenzDialog(neu, alle, Lizenz.FUNKTION).open();
    lade();
  }

  private static void faerbe(TableItem zeile)
  {
    Lizenz l = (Lizenz) zeile.getData();
    if (l != null && l.istUeberfaellig())
    {
      zeile.setForeground(Color.ERROR.getSWTColor());
    }
  }

  private static List<Lizenz> ladeJahr() throws RemoteException
  {
    return jahr == null ? Lizenz.alle() : Lizenz.jahr(jahr);
  }

  private void lade() throws RemoteException
  {
    alle = ladeJahr();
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
    return alle.stream().filter(filter::passt)
        .filter(l -> l.passt(name, art, klasse)).toList();
  }

  private Lizenz gewaehlt() throws ApplicationException
  {
    if (tabelle.getSelection() instanceof Lizenz l)
    {
      return l;
    }
    throw new ApplicationException("Bitte zuerst ein Mitglied auswählen.");
  }

  private Lizenz aenderbar() throws ApplicationException
  {
    Lizenz l = gewaehlt();
    if (l.istVorjahr())
    {
      throw new ApplicationException("Diese Lizenz ist aus einem Vorjahr und "
          + "lässt sich nur ansehen.");
    }
    return l;
  }

  private void bearbeite() throws ApplicationException
  {
    Lizenz l = aenderbar();
    Dialoge.aktion(() -> {
      new LizenzDialog(l, alle, LizenzDialog.KEINE).open();
      lade();
    }).handleAction(null);
  }

  private void neuesJahr() throws Exception
  {
    int neues = Lizenz.naechstesJahr();
    List<Lizenz> alt = Lizenz.alle().stream()
        .filter(l -> l.hatLizenz() && !l.istAbJahr(neues))
        .toList();
    if (alt.isEmpty())
    {
      throw new ApplicationException(
          "Alle Lizenzen stehen schon auf dem Jahr " + neues + ".");
    }
    List<String> namen = new ArrayList<>();
    for (Lizenz l : alt)
    {
      namen.add(l.getName() + ", " + l.getArt()
          + (l.getKlasse().isEmpty() ? "" : " " + l.getKlasse()) + ", bisher "
          + (l.getJahr().isEmpty() ? "ohne Jahr" : l.getJahr()));
    }
    Dialoge.bestaetige("Neues Lizenzjahr " + neues,
        "Diese " + alt.size() + " Lizenzen werden für " + neues + " auf „"
            + Lizenz.ERWARTET + "“ gesetzt. Lizenzart, Klasse und Nummer "
            + "bleiben. Der bisherige Stand lässt sich danach über die "
            + "Auswahl „Lizenzjahr“ ansehen, nur die Rückfragen nicht. Bitte prüfe danach die Altersklassen, zum Beispiel "
            + "beim Wechsel von U23 zu Elite.",
        namen, "Neues Jahr beginnen");
    for (Lizenz l : alt)
    {
      l.beginneJahr(neues);
    }
    GUI.startView(LizenzenView.class, null);
  }

  private void speichereListe() throws Exception
  {
    StringBuilder s = new StringBuilder("\uFEFF"); // damit Excel UTF-8 erkennt
    csv(s, "Name", "Geburtsdatum", "Mitgliedsnummer Landesverband", "Lizenz",
        "Klasse / Funktion", "Nummer / UCI-ID", "Jahr", "Status", "Rückfrage", "Bis", "Verbandsportal bestellt",
        "Papierantrag");
    for (Lizenz l : gefiltert())
    {
      csv(s, l.getName(),
          l.getGeburtsdatum() == null ? "" : datum.format(l.getGeburtsdatum()),
          l.getVerbandsnummer(), l.getArt(), l.getKlasse(), l.getNummer(),
          l.getJahr(), l.getStatus(), l.getFrage(),
          l.getFrist() == null ? "" : datum.format(l.getFrist()),
          l.getPortal(), l.getPapier());
    }
    Files.writeString(Dialoge.datei(true, "Liste speichern",
        "lizenzen-" + (jahr == null
            ? new SimpleDateFormat("yyyy-MM-dd").format(new java.util.Date())
            : jahr),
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
