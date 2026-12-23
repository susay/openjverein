package radsport;

import java.io.File;
import java.util.List;

import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.FileDialog;
import org.eclipse.swt.widgets.Text;

import de.willuhn.jameica.gui.Action;
import de.willuhn.jameica.gui.GUI;
import de.willuhn.jameica.gui.dialogs.AbstractDialog;
import de.willuhn.jameica.gui.parts.ButtonArea;
import de.willuhn.jameica.gui.util.SimpleContainer;
import de.willuhn.jameica.system.OperationCanceledException;
import de.willuhn.jameica.system.Settings;
import de.willuhn.logging.Logger;
import de.willuhn.util.ApplicationException;

/** Gemeinsame Dialoge des Plugins. */
final class Dialoge
{
  static final int BREITE = 640;

  private static final Settings SETTINGS = new Settings(Plugin.class);

  private Dialoge()
  {
  }

  interface Schritt
  {
    void run() throws Exception;
  }

  /** Führt einen Schritt aus und zeigt Fehler verständlich an. */
  static Action aktion(Schritt schritt)
  {
    return context -> {
      try
      {
        schritt.run();
      }
      catch (OperationCanceledException e)
      {
        // vom Benutzer abgebrochen
      }
      catch (ApplicationException e)
      {
        Logger.error("Radsport: " + e.getMessage(), e);
        zeige("Das hat nicht geklappt", e.getMessage(), List.of());
      }
      catch (Exception e)
      {
        Logger.error("Radsport", e);
        zeige("Das hat nicht geklappt", "Unerwarteter Fehler: "
            + e.getMessage() + "\nEinzelheiten stehen im Protokoll.",
            List.of());
      }
    };
  }

  /** Dateiauswahl, merkt sich den Ordner. */
  static File datei(boolean speichern, String titel, String vorschlag,
      String endung) throws OperationCanceledException
  {
    FileDialog d = new FileDialog(GUI.getShell(),
        speichern ? SWT.SAVE : SWT.OPEN);
    d.setText(titel);
    d.setFilterExtensions(new String[] { "*" + endung });
    d.setFilterPath(
        SETTINGS.getString("ordner", System.getProperty("user.home")));
    d.setOverwrite(true);
    if (vorschlag != null)
    {
      d.setFileName(vorschlag + endung);
    }
    String pfad = d.open();
    if (pfad == null)
    {
      throw new OperationCanceledException();
    }
    File f = new File(speichern && !pfad.endsWith(endung) ? pfad + endung
        : pfad);
    SETTINGS.setAttribute("ordner", f.getParent());
    return f;
  }

  /**
   * Platz für Text und Knöpfe. SWT rechnet den Zeilenumbruch bei der
   * Dialoghöhe nicht mit, die Knöpfe wären sonst abgeschnitten.
   */
  static int hoehe(String text)
  {
    return 130 + 22 * (int) text.lines().mapToLong(z -> z.length() / 70 + 1)
        .sum();
  }

  static void zeige(String titel, String text, List<String> zeilen)
  {
    try
    {
      new TextFenster(titel, text, zeilen, null).open();
    }
    catch (OperationCanceledException e)
    {
      // mit Escape geschlossen
    }
    catch (Exception e)
    {
      Logger.error("Radsport", e);
    }
  }

  /** Fragt nach, bricht bei Nein mit OperationCanceledException ab. */
  static void bestaetige(String titel, String text, List<String> zeilen,
      String ja) throws Exception
  {
    if (!Boolean.TRUE.equals(new TextFenster(titel, text, zeilen, ja).open()))
    {
      throw new OperationCanceledException();
    }
  }

  /** Text, darunter bei Bedarf eine Liste, die sich scrollen lässt. */
  private static final class TextFenster extends AbstractDialog<Boolean>
  {
    private final String text;

    private final List<String> zeilen;

    private final String ja;

    private Boolean ergebnis = false;

    private TextFenster(String titel, String text, List<String> zeilen,
        String ja)
    {
      super(POSITION_CENTER, true);
      setTitle(titel);
      setSize(BREITE, hoehe(text) + (zeilen.isEmpty() ? 0 : 280));
      this.text = text;
      this.zeilen = zeilen;
      this.ja = ja;
    }

    @Override
    protected void paint(Composite parent)
    {
      SimpleContainer c = new SimpleContainer(parent, true);
      c.addText(text, true);
      if (!zeilen.isEmpty())
      {
        Text liste = new Text(c.getComposite(), SWT.MULTI | SWT.BORDER
            | SWT.READ_ONLY | SWT.WRAP | SWT.V_SCROLL);
        liste.setText(String.join("\n", zeilen));
        liste.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true, 2,
            1));
      }
      ButtonArea b = new ButtonArea();
      if (ja != null)
      {
        b.addButton(ja, x -> {
          ergebnis = true;
          close();
        }, null, false, "ok.png");
      }
      b.addButton(ja == null ? "Schließen" : "Abbrechen", x -> close(), null,
          true, "process-stop.png");
      c.addButtonArea(b);
    }

    @Override
    protected Boolean getData()
    {
      return ergebnis;
    }
  }
}
