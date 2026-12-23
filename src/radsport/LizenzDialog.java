package radsport;

import java.rmi.RemoteException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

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

/** Bearbeitet die Lizenz eines Mitglieds. */
class LizenzDialog extends AbstractDialog<Void>
{
  private static final String KEINE = "keine Lizenz";

  private final Lizenz lizenz;

  private final Map<Feld, Input> felder = new EnumMap<>(Feld.class);

  LizenzDialog(Lizenz lizenz) throws RemoteException
  {
    super(POSITION_CENTER);
    this.lizenz = lizenz;
    setTitle("Lizenz von " + lizenz.getName());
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
    add(c, Feld.ART, new SelectInput(arten,
        neu ? Lizenz.RENNSPORT : lizenz.getArt()));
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
    c.addHeadline("Nur bei Rennsportlizenzen");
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

  private void add(SimpleContainer c, Feld feld, Input input)
  {
    felder.put(feld, input);
    c.addLabelPair(feld.label, input);
  }

  private void speichere() throws Exception
  {
    Map<Feld, Object> werte = new EnumMap<>(Feld.class);
    felder.forEach((f, input) -> werte.put(f, input.getValue()));
    if (KEINE.equals(werte.get(Feld.ART)))
    {
      werte.replaceAll((f, wert) -> null);
    }
    lizenz.speichere(werte);
  }

  @Override
  protected Void getData()
  {
    return null;
  }
}
