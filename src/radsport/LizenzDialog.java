package radsport;

import java.rmi.RemoteException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Composite;

import de.willuhn.jameica.gui.dialogs.AbstractDialog;
import de.willuhn.jameica.gui.input.CheckboxInput;
import de.willuhn.jameica.gui.input.DateInput;
import de.willuhn.jameica.gui.input.Input;
import de.willuhn.jameica.gui.input.IntegerInput;
import de.willuhn.jameica.gui.input.SelectInput;
import de.willuhn.jameica.gui.input.TextAreaInput;
import de.willuhn.jameica.gui.input.TextInput;
import de.willuhn.jameica.gui.parts.ButtonArea;
import de.willuhn.jameica.gui.util.SimpleContainer;
import radsport.Lizenz.Feld;

/** Bearbeitet Verbandsnummer und Lizenz eines Mitglieds. */
class LizenzDialog extends AbstractDialog<Void>
{
  static final String KEINE = "keine Lizenz";

  private final Lizenz lizenz;

  /** Felder, die in dieser Datenbank angelegt sind. */
  private final Set<Feld> vorhandene;

  private final Map<Feld, Input> felder = new EnumMap<>(Feld.class);

  private final List<Lizenz> alle;

  /** Vorauswahl, solange noch keine Lizenz eingetragen ist. */
  private final String vorgabe;

  LizenzDialog(Lizenz lizenz, List<Lizenz> alle, String vorgabe) throws RemoteException
  {
    super(POSITION_CENTER);
    this.lizenz = lizenz;
    this.vorhandene = lizenz.vorhandene();
    this.alle = alle;
    this.vorgabe = vorgabe;
    setTitle("Verband und Lizenz: " + lizenz.getName());
    setSize(620, SWT.DEFAULT);
  }

  @Override
  protected void paint(Composite parent)
  {
    boolean neu = !lizenz.hatLizenz();
    List<String> arten = new ArrayList<>(Lizenz.ARTEN);
    if (!neu && !arten.contains(lizenz.getArt()))
    {
      arten.add(lizenz.getArt());
    }
    arten.add(KEINE);
    SimpleContainer c = new SimpleContainer(parent);
    add(c, Feld.VERBANDSNUMMER,
        new TextInput(lizenz.getVerbandsnummer(), 50));
    SelectInput art = new SelectInput(arten, neu ? vorgabe : lizenz.getArt());
    SelectInput klasse = new SelectInput(klassen(art), lizenz.getKlasse());
    klasse.setEditable(true);
    art.addListener(e -> {
      klasse.setList(klassen(art));
      klasse.setValue("");
    });
    // addLabelPair zeichnet sofort, Listener wirken nur, wenn sie schon da sind
    add(c, Feld.ART, art);
    add(c, Feld.KLASSE, klasse);
    add(c, Feld.NUMMER, new TextInput(lizenz.getNummer(), 50));
    Object jahr = lizenz.get(Feld.JAHR);
    add(c, Feld.JAHR, new IntegerInput(
        jahr == null ? Lizenz.naechstesJahr() : (Integer) jahr));
    add(c, Feld.STATUS, new SelectInput(Lizenz.STATUS,
        lizenz.getStatus().isEmpty() ? Lizenz.ERWARTET : lizenz.getStatus()));
    TextAreaInput frage = new TextAreaInput(lizenz.getFrage(), 1000);
    frage.setHeight(70);
    add(c, Feld.FRAGE, frage);
    add(c, Feld.FRIST, new DateInput(lizenz.getFrist()));
    c.addHeadline("Nicht bei Breitensportlizenzen");
    add(c, Feld.PORTAL, new CheckboxInput(
        Boolean.TRUE.equals(lizenz.get(Feld.PORTAL))));
    add(c, Feld.PAPIER, new CheckboxInput(
        Boolean.TRUE.equals(lizenz.get(Feld.PAPIER))));

    ButtonArea b = new ButtonArea();
    b.addButton("Speichern", Dialoge.aktion(() -> {
      speichere();
      close();
    }), null, true, "document-save.png");
    b.addButton("Abbrechen", x -> close(), null, false, "process-stop.png");
    c.addButtonArea(b);
  }

  /** Leer steht vorn, die Klasse muss nicht angegeben werden. */
  private List<String> klassen(SelectInput art)
  {
    List<String> erg = Lizenz.klassen((String) art.getValue(), alle);
    erg.add(0, "");
    return erg;
  }

  private void add(SimpleContainer c, Feld feld, Input input)
  {
    if (vorhandene.contains(feld))
    {
      felder.put(feld, input);
      c.addLabelPair(feld.label, input);
    }
  }

  private void speichere() throws Exception
  {
    Map<Feld, Object> werte = new EnumMap<>(Feld.class);
    felder.forEach((f, input) -> werte.put(f, input.getValue()));
    if (KEINE.equals(werte.get(Feld.ART)))
    {
      werte.replaceAll(
          (f, wert) -> f == Feld.VERBANDSNUMMER ? wert : null);
    }
    lizenz.speichere(werte);
  }

  @Override
  protected Void getData()
  {
    return null;
  }
}
