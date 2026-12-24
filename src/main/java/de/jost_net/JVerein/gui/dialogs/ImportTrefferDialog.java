package de.jost_net.JVerein.gui.dialogs;

import java.util.List;

import org.eclipse.swt.widgets.Composite;

import de.jost_net.JVerein.gui.dialogs.ImportTrefferDialog.Auswahl;
import de.jost_net.JVerein.io.ImportTreffer;
import de.willuhn.jameica.gui.dialogs.AbstractDialog;
import de.willuhn.jameica.gui.parts.ButtonArea;
import de.willuhn.jameica.gui.parts.TablePart;
import de.willuhn.jameica.gui.util.SimpleContainer;

/**
 * Fragt, ob Mitglieder aktualisiert werden sollen, die es nach Name und
 * Geburtsdatum schon gibt, für die in der Importdatei aber keine ID steht.
 */
public class ImportTrefferDialog extends AbstractDialog<Auswahl>
{
  public enum Auswahl
  {
    AKTUALISIEREN,
    NEU_ANLEGEN,
    ABBRECHEN
  }

  private final List<ImportTreffer> treffer;

  private final String ursache;

  private Auswahl auswahl = Auswahl.ABBRECHEN;

  /**
   * @param ursache
   *          Warum der Import die Mitglieder nicht selbst zuordnen kann
   */
  public ImportTrefferDialog(List<ImportTreffer> treffer, String ursache)
  {
    super(POSITION_CENTER);
    this.treffer = treffer;
    this.ursache = ursache;
    setTitle("Mitglieder sind schon vorhanden");
    setSize(800, 500);
  }

  @Override
  protected void paint(Composite parent) throws Exception
  {
    SimpleContainer kopf = new SimpleContainer(parent);
    kopf.addText(ursache, true);
    kopf.addText("Sollen die folgenden Mitglieder (" + treffer.size()
        + ") aktualisiert werden? Dann ersetzen alle Spalten der Datei die "
        + "bisherigen Werte, auch IBAN und Beitragsgruppe. Leere Zellen "
        + "können Werte löschen, darauf wird vor dem Speichern hingewiesen.",
        true);

    TablePart tabelle = new TablePart(treffer, null);
    tabelle.addColumn("Zeile", "zeile");
    tabelle.addColumn("Mitglied", "mitglied");
    tabelle.addColumn("ID in OpenJVerein", "id");
    tabelle.paint(parent);

    ButtonArea buttons = new ButtonArea();
    buttons.addButton("Vorhandene aktualisieren",
        context -> waehle(Auswahl.AKTUALISIEREN), null, false, "ok.png");
    buttons.addButton("Doppelt anlegen",
        context -> waehle(Auswahl.NEU_ANLEGEN), null, false,
        "document-new.png");
    buttons.addButton("Import abbrechen", context -> close(), null, true,
        "process-stop.png");
    buttons.paint(parent);
  }

  private void waehle(Auswahl neu)
  {
    auswahl = neu;
    close();
  }

  @Override
  protected Auswahl getData()
  {
    return auswahl;
  }
}
