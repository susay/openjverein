package radsport;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import de.willuhn.jameica.gui.AbstractView;
import de.willuhn.jameica.gui.GUI;
import de.willuhn.jameica.gui.input.IntegerInput;
import de.willuhn.jameica.gui.input.LabelInput;
import de.willuhn.jameica.gui.input.TextInput;
import de.willuhn.jameica.gui.parts.ButtonArea;
import de.willuhn.jameica.gui.util.LabelGroup;
import de.willuhn.jameica.system.Settings;
import de.willuhn.util.ApplicationException;

/** Datei für die Bestandserhebung beim Landessportbund NRW. */
public class LsbView extends AbstractView
{
  private static final String VERBAND = "lsb.verband";

  private final Settings settings = new Settings(Plugin.class);

  private IntegerInput jahr;

  private TextInput verband;

  private LabelInput zahlen;

  private LabelInput offen;

  @Override
  public void bind() throws Exception
  {
    GUI.getView().setTitle("LSB-Meldung");
    LabelGroup g = new LabelGroup(getParent(),
        "Bestandserhebung Landessportbund NRW");
    g.addText("Gezählt werden alle Mitglieder am 1. Januar des Meldejahrs, "
        + "aktive und passive. Alle werden einem Fachverband zugeordnet. Die "
        + "Kennziffer eures Fachverbands steht im Vereinsportal des LSB unter "
        + "Vereinsangaben, Sportarten.", true);
    jahr = new IntegerInput(LsbMeldung.naechstesJahr());
    g.addLabelPair("Meldejahr", jahr);
    verband = new TextInput(settings.getString(VERBAND, ""), 4);
    g.addLabelPair("Kennziffer Fachverband", verband);
    zahlen = new LabelInput("");
    g.addLabelPair("Mitglieder", zahlen);
    offen = new LabelInput("");
    g.addLabelPair("Zu klären", offen);
    jahr.addListener(e -> {
      try
      {
        zeige(meldung());
      }
      catch (Exception ex)
      {
        zahlen.setValue("Bitte ein gültiges Meldejahr eintragen.");
      }
    });

    ButtonArea b = new ButtonArea();
    b.addButton("Offene Punkte ansehen", Dialoge.aktion(this::zeigeOffene),
        null, false, "system-search.png");
    b.addButton("Datei für den LSB speichern", Dialoge.aktion(this::speichere),
        null, true, "document-save.png");
    b.paint(getParent());
    zeige(meldung());
  }

  private LsbMeldung meldung() throws Exception
  {
    Integer j = (Integer) jahr.getValue();
    if (j == null || j < 2000 || j > 2100)
    {
      throw new ApplicationException("Bitte ein gültiges Meldejahr eintragen.");
    }
    return new LsbMeldung(Datenbank.verbindung(), j);
  }

  private void zeige(LsbMeldung m)
  {
    zahlen.setValue(m.gesamt() + " (" + m.anzahl("m") + " männlich, "
        + m.anzahl("w") + " weiblich, "
        + (m.anzahl("d") > 0 ? m.anzahl("d") + " divers, " : "")
        + m.anzahl("k") + " ohne Angabe)");
    offen.setValue(m.fehlend.isEmpty() && m.juristisch.isEmpty() ? "nichts"
        : m.fehlend.size() + " Geburtsdaten, " + m.juristisch.size()
            + " juristische Personen");
  }

  private void zeigeOffene() throws Exception
  {
    LsbMeldung m = meldung();
    zeige(m);
    List<String> zeilen = new ArrayList<>(m.fehlend);
    m.juristisch.forEach(
        n -> zeilen.add(n + ": juristische Person, wird nicht gemeldet"));
    Dialoge.zeige("Offene Punkte",
        zeilen.isEmpty() ? "Es gibt keine offenen Punkte."
            : "Diese Einträge bitte prüfen:",
        zeilen);
  }

  private void speichere() throws Exception
  {
    LsbMeldung m = meldung();
    zeige(m);
    String csv = m.csv((String) verband.getValue());
    settings.setAttribute(VERBAND,
        LsbMeldung.pruefeVerband((String) verband.getValue()));
    var ziel = Dialoge.datei(true, "LSB-Meldung speichern",
        "lsb-meldung-" + jahr.getValue(), ".csv");
    Files.writeString(ziel.toPath(), csv, StandardCharsets.UTF_8);
    Dialoge.zeige("LSB-Meldung gespeichert", "Die Datei " + ziel.getName()
        + " enthält " + m.gesamt() + " Mitglieder. Bitte im Vereinsportal des "
        + "LSB hochladen und dort die Zahlen vergleichen. Sie enthält keine "
        + "Namen.", List.of());
  }
}
