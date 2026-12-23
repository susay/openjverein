package radsport;

import java.math.BigDecimal;
import java.rmi.RemoteException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Composite;

import de.jost_net.JVerein.Einstellungen;
import de.jost_net.JVerein.Einstellungen.Property;
import de.jost_net.JVerein.gui.input.BigDecimalInput;
import de.jost_net.JVerein.keys.ArtBuchungsart;
import de.jost_net.JVerein.rmi.Buchungsart;
import de.willuhn.datasource.rmi.DBIterator;
import de.willuhn.jameica.gui.AbstractView;
import de.willuhn.jameica.gui.GUI;
import de.willuhn.jameica.gui.dialogs.AbstractDialog;
import de.willuhn.jameica.gui.formatter.CurrencyFormatter;
import de.willuhn.jameica.gui.input.DateInput;
import de.willuhn.jameica.gui.input.IntegerInput;
import de.willuhn.jameica.gui.input.SelectInput;
import de.willuhn.jameica.gui.parts.ButtonArea;
import de.willuhn.jameica.gui.parts.TablePart;
import de.willuhn.jameica.gui.util.LabelGroup;
import de.willuhn.jameica.gui.util.SimpleContainer;
import de.willuhn.jameica.system.Settings;
import de.willuhn.util.ApplicationException;
import radsport.Kosten.Plan;
import radsport.Kosten.Posten;
import radsport.Kosten.Vorschlag;

/** Kosten je Lizenztyp und Vorschläge für Zusatzbeträge. */
public class KostenView extends AbstractView
{
  private static final Settings SETTINGS = new Settings(Plugin.class);

  private static final String BUCHUNGSART = "kosten-buchungsart";

  private TablePart tabelle;

  @Override
  public void bind() throws Exception
  {
    GUI.getView().setTitle("Lizenzkosten");
    LabelGroup g = new LabelGroup(getParent(), "Zusatzbeträge");
    g.addText("Aus den Kosten je Lizenztyp entstehen Zusatzbeträge bei den "
        + "Mitgliedern. Sie werden mit dem nächsten Abrechnungslauf ab der "
        + "Fälligkeit eingezogen, wenn dort „Zusatzbeträge“ angehakt ist.",
        true);
    int naechstes = Lizenz.naechstesJahr();
    IntegerInput jahr = new IntegerInput(naechstes);
    g.addLabelPair("Lizenzjahr", jahr);
    DateInput faellig = new DateInput(
        java.sql.Date.valueOf(LocalDate.of(naechstes, 1, 1)));
    g.addLabelPair("Fällig am", faellig);
    SelectInput buchungsart = buchungsart();
    g.addLabelPair("Buchungsart", buchungsart);

    tabelle = new TablePart(posten(), x -> aendere());
    tabelle.addColumn("Lizenzart", "art");
    tabelle.addColumn("Klasse / Funktion", "klasse",
        k -> "".equals(k) ? "ohne Angabe" : String.valueOf(k));
    tabelle.addColumn("Kosten je Jahr", "betrag", euro());
    tabelle.setRememberColWidths(true);
    tabelle.paint(getParent());

    ButtonArea b = new ButtonArea();
    b.addButton("Betrag ändern", x -> aendere(), null, false,
        "document-open.png");
    b.addButton("Zusatzbeträge vorschlagen", Dialoge.aktion(() -> {
      Buchungsart art = (Buchungsart) buchungsart.getValue();
      SETTINGS.setAttribute(BUCHUNGSART, art == null ? null : art.getID());
      schlageVor((Integer) jahr.getValue(), (Date) faellig.getValue(), art);
    }), null, true, "list-add.png");
    b.paint(getParent());
  }

  private static CurrencyFormatter euro()
  {
    return new CurrencyFormatter("€", Einstellungen.BIGDECIMALFORMAT);
  }

  private static List<Posten> posten() throws RemoteException
  {
    return Kosten.posten(SETTINGS, Lizenz.alle());
  }

  private static SelectInput buchungsart() throws RemoteException
  {
    List<Buchungsart> arten = new ArrayList<>();
    Buchungsart bisher = null;
    DBIterator<Buchungsart> it = Einstellungen.getDBService()
        .createList(Buchungsart.class);
    it.addFilter("art = ?", ArtBuchungsart.EINNAHME);
    it.setOrder("ORDER BY bezeichnung");
    while (it.hasNext())
    {
      Buchungsart a = it.next();
      arten.add(a);
      if (a.getID().equals(SETTINGS.getString(BUCHUNGSART, null)))
      {
        bisher = a;
      }
    }
    SelectInput erg = new SelectInput(arten, bisher);
    erg.setAttribute("bezeichnung");
    erg.setPleaseChoose("keine");
    return erg;
  }

  private void aendere() throws ApplicationException
  {
    if (!(tabelle.getSelection() instanceof Posten p))
    {
      throw new ApplicationException("Bitte zuerst eine Zeile auswählen.");
    }
    Dialoge.aktion(() -> {
      if (Boolean.TRUE.equals(new BetragDialog(p).open()))
      {
        tabelle.removeAll();
        for (Posten neu : posten())
        {
          tabelle.addItem(neu);
        }
      }
    }).handleAction(null);
  }

  private static void schlageVor(Integer jahr, Date faellig, Buchungsart art)
      throws Exception
  {
    if (new Austausch().standDerKopie() != null)
    {
      throw new ApplicationException("Hier wird mit einer Kopie gearbeitet. "
          + "Zusatzbeträge legt der Kassierer in seinem Bestand an.");
    }
    if (!Boolean.TRUE
        .equals(Einstellungen.getEinstellung(Property.ZUSATZBETRAG)))
    {
      throw new ApplicationException("Zusatzbeträge sind in OpenJVerein "
          + "ausgeschaltet und würden nicht eingezogen. Bitte unter "
          + "Administration, Einstellungen, Anzeige einschalten.");
    }
    if (jahr == null || faellig == null)
    {
      throw new ApplicationException(
          "Bitte Lizenzjahr und Fälligkeit eintragen.");
    }
    Plan plan = Kosten.plane(jahr, posten());
    if (plan.neu().isEmpty())
    {
      Dialoge.zeige("Zusatzbeträge " + jahr, "Es gibt nichts Neues "
          + "anzulegen. Schon vorhanden: " + plan.vorhanden() + ".",
          plan.hinweise());
      return;
    }
    List<Vorschlag> auswahl = new VorschlagDialog(jahr, plan).open();
    if (auswahl != null && !auswahl.isEmpty())
    {
      Kosten.lege(auswahl, faellig, art);
      GUI.getStatusBar()
          .setSuccessText(auswahl.size() + " Zusatzbeträge angelegt");
    }
  }

  private static final class BetragDialog extends AbstractDialog<Boolean>
  {
    private final Posten posten;

    private boolean gespeichert;

    private BetragDialog(Posten posten)
    {
      super(POSITION_CENTER);
      this.posten = posten;
      setTitle("Kosten: " + (posten.getArt() + " " + posten.getKlasse())
          .trim());
      setSize(420, SWT.DEFAULT);
    }

    @Override
    protected void paint(Composite parent)
    {
      SimpleContainer c = new SimpleContainer(parent);
      BigDecimalInput betrag = new BigDecimalInput(posten.getBetrag(),
          Einstellungen.BIGDECIMALFORMAT);
      betrag.setComment("€, leer heißt keine Kosten");
      c.addLabelPair("Betrag", betrag);
      ButtonArea b = new ButtonArea();
      b.addButton("Speichern", Dialoge.aktion(() -> {
        BigDecimal wert = (BigDecimal) betrag.getValue();
        if (wert != null && wert.signum() < 0)
        {
          throw new ApplicationException("Der Betrag darf nicht negativ sein.");
        }
        Kosten.speichere(SETTINGS, posten, wert);
        gespeichert = true;
        close();
      }), null, true, "document-save.png");
      b.addButton("Abbrechen", x -> close(), null, false, "process-stop.png");
      c.addButtonArea(b);
    }

    @Override
    protected Boolean getData()
    {
      return gespeichert;
    }
  }

  /** Liste zum Abhaken. Wer noch „erwartet“ ist, ist nicht vorausgewählt. */
  private static final class VorschlagDialog
      extends AbstractDialog<List<Vorschlag>>
  {
    private final Plan plan;

    private List<Vorschlag> auswahl;

    private VorschlagDialog(int jahr, Plan plan)
    {
      super(POSITION_CENTER, true);
      this.plan = plan;
      setTitle("Zusatzbeträge " + jahr);
      setSize(760, 560);
    }

    @Override
    protected void paint(Composite parent) throws Exception
    {
      SimpleContainer c = new SimpleContainer(parent, true);
      c.addText("Für die angehakten Lizenzen wird ein Zusatzbetrag angelegt. "
          + "Lizenzen mit dem Status „" + Lizenz.ERWARTET + "“ sind nicht "
          + "vorausgewählt, weil noch kein Antrag gestellt ist. Schon "
          + "vorhanden: " + plan.vorhanden() + ".", true);
      if (!plan.hinweise().isEmpty())
      {
        c.addText("Bitte prüfen: " + String.join(" ", plan.hinweise()), true);
      }
      TablePart liste = new TablePart(plan.neu(), null);
      liste.setCheckable(true);
      liste.setRememberColWidths(true);
      liste.addColumn("Name", "name");
      liste.addColumn("Buchungstext", "text");
      liste.addColumn("Status", "status");
      liste.addColumn("Betrag", "betrag", euro());
      liste.paint(c.getComposite());
      for (Vorschlag v : plan.neu())
      {
        liste.setChecked(v, !v.getStatus().equals(Lizenz.ERWARTET)
            && !v.getStatus().isEmpty());
      }
      ButtonArea b = new ButtonArea();
      b.addButton("Anlegen", Dialoge.aktion(() -> {
        auswahl = new ArrayList<>();
        for (Object o : liste.getItems(true))
        {
          auswahl.add((Vorschlag) o);
        }
        if (auswahl.isEmpty())
        {
          throw new ApplicationException("Es ist nichts angehakt.");
        }
        close();
      }), null, false, "ok.png");
      b.addButton("Abbrechen", x -> {
        auswahl = null;
        close();
      }, null, true, "process-stop.png");
      c.addButtonArea(b);
    }

    @Override
    protected List<Vorschlag> getData()
    {
      return auswahl;
    }
  }
}
