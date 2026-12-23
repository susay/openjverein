package de.jost_net.JVerein.gui.dialogs;

import java.util.List;
import java.util.stream.Collectors;

import org.eclipse.swt.SWT;
import org.eclipse.swt.dnd.Clipboard;
import org.eclipse.swt.dnd.TextTransfer;
import org.eclipse.swt.dnd.Transfer;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Text;

import de.jost_net.JVerein.io.ImportMeldung;
import de.willuhn.jameica.gui.GUI;
import de.willuhn.jameica.gui.dialogs.AbstractDialog;
import de.willuhn.jameica.gui.parts.ButtonArea;
import de.willuhn.jameica.gui.parts.TablePart;
import de.willuhn.jameica.gui.util.SimpleContainer;

/**
 * Zeigt alle Fehler und Hinweise einer Importdatei. Gibt es nur Hinweise, kann
 * trotzdem importiert werden.
 */
public class ImportMeldungenDialog extends AbstractDialog<Boolean>
{
  private final List<ImportMeldung> meldungen;

  private final boolean fehler;

  private boolean importieren = false;

  public ImportMeldungenDialog(List<ImportMeldung> meldungen)
  {
    super(POSITION_CENTER);
    this.meldungen = meldungen;
    this.fehler = meldungen.stream().anyMatch(ImportMeldung::fehler);
    setTitle(fehler ? "Fehler in der Importdatei"
        : "Hinweise zur Importdatei");
    setSize(1000, 500);
  }

  @Override
  protected void paint(Composite parent) throws Exception
  {
    SimpleContainer kopf = new SimpleContainer(parent);
    kopf.addText(fehler
        ? "Es wurde nichts gespeichert. Bitte die Fehler in der Datei "
            + "korrigieren und den Import neu starten. Die Zeilennummern "
            + "sind dieselben wie in Excel."
        : "Bitte prüfen, ob das so gewollt ist. Bis jetzt wurde nichts "
            + "gespeichert. Die Zeilennummern sind dieselben wie in Excel.",
        true);

    TablePart tabelle = new TablePart(meldungen, null);
    tabelle.addColumn("Art", "art");
    tabelle.addColumn("Zeile", "zeile");
    tabelle.addColumn("Spalte", "spalte");
    tabelle.addColumn("Wert", "wert");
    tabelle.addColumn("Meldung", "text");
    tabelle.paint(parent);

    // Lange Meldungen sind in der Tabelle abgeschnitten
    Text ganzeMeldung = new Text(parent,
        SWT.BORDER | SWT.MULTI | SWT.WRAP | SWT.READ_ONLY | SWT.V_SCROLL);
    GridData layout = new GridData(GridData.FILL_HORIZONTAL);
    layout.heightHint = 3 * ganzeMeldung.getLineHeight();
    ganzeMeldung.setLayoutData(layout);
    ganzeMeldung.setText(meldungen.get(0).toString());
    tabelle.addSelectionListener(event -> {
      if (tabelle.getSelection() instanceof ImportMeldung meldung)
      {
        ganzeMeldung.setText(meldung.toString());
      }
    });

    ButtonArea buttons = new ButtonArea();
    buttons.addButton("Liste kopieren", context -> kopieren(), null, false,
        "edit-copy.png");
    if (!fehler)
    {
      buttons.addButton("Trotzdem importieren", context -> {
        importieren = true;
        close();
      }, null, false, "ok.png");
    }
    buttons.addButton(fehler ? "Schließen" : "Import abbrechen",
        context -> close(), null, true, "process-stop.png");
    buttons.paint(parent);
  }

  private void kopieren()
  {
    String text = meldungen.stream().map(m -> m.getArt() + ": " + m)
        .collect(Collectors.joining(System.lineSeparator()));
    Clipboard clipboard = new Clipboard(GUI.getDisplay());
    clipboard.setContents(new Object[] { text },
        new Transfer[] { TextTransfer.getInstance() });
    clipboard.dispose();
  }

  /**
   * @return true, wenn trotz der Hinweise importiert werden soll
   */
  @Override
  protected Boolean getData()
  {
    return importieren;
  }
}
