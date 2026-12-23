package radsport;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import org.eclipse.swt.widgets.Composite;

import de.willuhn.jameica.gui.AbstractView;
import de.willuhn.jameica.gui.GUI;
import de.willuhn.jameica.gui.dialogs.AbstractDialog;
import de.willuhn.jameica.gui.input.TextInput;
import de.willuhn.jameica.gui.internal.action.FileClose;
import de.willuhn.jameica.gui.parts.ButtonArea;
import de.willuhn.jameica.gui.util.LabelGroup;
import de.willuhn.jameica.gui.util.SimpleContainer;

/** Datenaustausch zwischen GF und Kassierer. */
public class AustauschView extends AbstractView
{
  private Austausch austausch;

  @Override
  public void bind() throws Exception
  {
    GUI.getView().setTitle("Datenaustausch");
    austausch = new Austausch();

    LabelGroup pw = new LabelGroup(getParent(), "Passwort");
    pw.addText(austausch.getPasswort() == null
        ? "Noch kein Passwort hinterlegt. Bitte auf einem Rechner erzeugen und "
            + "auf dem anderen eintippen. Danach wird jede Datei automatisch "
            + "verschlüsselt."
        : "Das Passwort ist hinterlegt. Jede Datei wird automatisch "
            + "verschlüsselt.",
        true);
    knopf(pw, "Passwort für den Austausch", "document-properties.png",
        () -> new PasswortDialog(austausch).open());

    LabelGroup gf = new LabelGroup(getParent(), "Rechner des GF");
    String stand = austausch.standDerKopie();
    gf.addText(stand == null
        ? "Auf diesem Rechner wurde noch keine Kopie übernommen."
        : "Dieser Rechner arbeitet mit der Kopie vom " + stand + ".", true);
    ButtonArea g = new ButtonArea();
    g.addButton("Eigene Änderungen ansehen", Dialoge.aktion(this::ansehen),
        null, false, "system-search.png");
    g.addButton("Änderungen an den Kassierer", Dialoge.aktion(this::schicke),
        null, false, "document-save.png");
    g.addButton("Neue Kopie übernehmen", Dialoge.aktion(this::uebernimm), null,
        false, "document-open.png");
    gf.addButtonArea(g);

    LabelGroup ks = new LabelGroup(getParent(),
        "Rechner des Kassierers (Hauptbestand)");
    ks.addText("Erst die Änderungen vom GF einlesen, danach eine neue Kopie "
        + "für den GF erstellen.", true);
    ButtonArea k = new ButtonArea();
    k.addButton("Änderungen vom GF einlesen", Dialoge.aktion(this::lies), null,
        false, "document-open.png");
    k.addButton("Kopie für den GF erstellen", Dialoge.aktion(this::kopiere),
        null, false, "document-save.png");
    ks.addButtonArea(k);

    LabelGroup si = new LabelGroup(getParent(), "Sicherung");
    Paket letzte = austausch.letzteSicherung();
    si.addText(letzte == null
        ? "Vor jedem Einlesen legt das Programm hier eine Sicherung an."
        : "Letzte Sicherung vom " + austausch.stand(letzte)
            + ", angelegt vor dem letzten Einlesen.",
        true);
    if (letzte != null)
    {
      ButtonArea s = new ButtonArea();
      s.addButton("Letzte Sicherung zurückholen",
          Dialoge.aktion(() -> holeZurueck(letzte)), null, false,
          "edit-undo.png");
      si.addButtonArea(s);
    }
  }

  private static void knopf(LabelGroup gruppe, String text, String icon,
      Dialoge.Schritt schritt)
  {
    ButtonArea b = new ButtonArea();
    b.addButton(text, Dialoge.aktion(() -> {
      schritt.run();
      neuZeigen();
    }), null, false, icon);
    gruppe.addButtonArea(b);
  }

  private static void neuZeigen()
  {
    GUI.startView(AustauschView.class, null);
  }

  private static String name(String art)
  {
    return art + "-"
        + new SimpleDateFormat("yyyy-MM-dd-HHmm").format(new Date());
  }

  // -------------------------------------------------------------------- GF

  private void ansehen() throws Exception
  {
    List<String> zeilen = austausch.beschreibe(austausch.eigeneAenderungen());
    Dialoge.zeige("Eigene Änderungen",
        zeilen.isEmpty() ? "Seit der letzten Kopie wurde nichts geändert."
            : "Seit der Kopie vom " + austausch.standDerKopie() + ":",
        zeilen);
  }

  private void schicke() throws Exception
  {
    austausch.passwort();
    List<String> zeilen = austausch.beschreibe(austausch.eigeneAenderungen());
    if (!zeilen.isEmpty())
    {
      Dialoge.bestaetige("Änderungen an den Kassierer",
          "Diese Änderungen kommen in die Datei:", zeilen,
          "Datei speichern");
    }
    File ziel = Dialoge.datei(true, "Änderungen speichern",
        name("aenderungen-vom-gf"), Austausch.ENDUNG);
    austausch.schreibeAenderungen(ziel);
    Dialoge.zeige("Änderungen gespeichert",
        "Die Datei " + ziel.getName() + " ist verschlüsselt gespeichert. "
            + "Schick sie dem Kassierer oder leg sie in den gemeinsamen "
            + "Ordner. Du kannst weiterarbeiten. Die nächste Datei enthält "
            + "auch diese Änderungen noch einmal.",
        List.of());
  }

  private void uebernimm() throws Exception
  {
    austausch.passwort();
    File quelle = Dialoge.datei(false, "Kopie vom Kassierer öffnen", null,
        Austausch.ENDUNG);
    Austausch.Kopie kopie = austausch.oeffneKopie(quelle);
    if (austausch.istHauptbestand())
    {
      Dialoge.bestaetige("Achtung, Hauptbestand",
          "Auf diesem Rechner wurden schon Kopien für den GF erstellt. Er ist "
              + "also vermutlich der Rechner des Kassierers. Wenn du "
              + "weitermachst, wird der gesamte Hauptbestand mit allen "
              + "Buchungen durch die Kopie ersetzt.",
          List.of(), "Trotzdem ersetzen");
    }
    if (kopie.offen() != null)
    {
      Dialoge.bestaetige("Änderungen gehen verloren",
          "Diese Änderungen sind in der neuen Kopie noch nicht enthalten. "
              + "Brich ab und schick sie zuerst dem Kassierer. Wenn du "
              + "weitermachst, sind sie auf diesem Rechner weg:",
          austausch.beschreibe(kopie.offen()), "Trotzdem übernehmen");
    }
    Dialoge.bestaetige("Kopie übernehmen", "Alle OpenJVerein-Daten auf diesem "
        + "Rechner werden durch die Kopie ersetzt. Vom bisherigen Stand wird "
        + "eine verschlüsselte Sicherung angelegt. Bankzugänge in Hibiscus "
        + "sind nicht betroffen. Danach beendet sich das Programm, bitte "
        + "starte es dann neu.", List.of(), "Kopie übernehmen");
    austausch.uebernehme(kopie);
    beende("Die Kopie ist übernommen.");
  }

  private void holeZurueck(Paket sicherung) throws Exception
  {
    Dialoge.bestaetige("Sicherung zurückholen", "Alle OpenJVerein-Daten auf "
        + "diesem Rechner werden auf den Stand vom "
        + austausch.stand(sicherung) + " zurückgesetzt. Alles, was danach "
        + "eingetragen wurde, fehlt dann. Danach beendet sich das Programm, "
        + "bitte starte es dann neu.", List.of(), "Sicherung zurückholen");
    austausch.stelleWiederHer(sicherung);
    beende("Die Sicherung ist zurückgeholt.");
  }

  /** Neustart, damit OpenJVerein nichts Altes im Speicher behält. */
  private static void beende(String text) throws Exception
  {
    Dialoge.zeige("Fertig", text + " Das Programm beendet sich jetzt. Bitte "
        + "starte es neu.", List.of());
    new FileClose().handleAction(null);
  }

  // ------------------------------------------------------------- Kassierer

  private void lies() throws Exception
  {
    austausch.passwort();
    File quelle = Dialoge.datei(false, "Änderungen vom GF öffnen", null,
        Austausch.ENDUNG);
    Austausch.Eingang eingang = austausch.oeffneAenderungen(quelle);
    Dialoge.bestaetige("Änderungen vom GF",
        "Diese Änderungen werden eingetragen. Vorher wird eine verschlüsselte "
            + "Sicherung angelegt.",
        eingang.vorschau(), "Eintragen");
    Aenderungen.Ergebnis erg = austausch.uebernehme(eingang);
    List<String> hinweise = new ArrayList<>(erg.hinweise);
    hinweise.addAll(eingang.aenderungen().hinweise);
    Dialoge.zeige("Änderungen eingetragen",
        "Eingetragen: " + erg.uebernommen + ". "
            + (hinweise.isEmpty() ? "" : "Bitte prüfe diese Punkte. ")
            + "Erstelle jetzt eine neue Kopie für den GF.",
        hinweise);
    neuZeigen();
  }

  private void kopiere() throws Exception
  {
    austausch.passwort();
    if (austausch.standDerKopie() != null)
    {
      Dialoge.bestaetige("Kopie erstellen",
          "Dieser Rechner arbeitet selbst mit einer Kopie, er ist also "
              + "vermutlich der Rechner des GF. Der Kassierer braucht von hier "
              + "nur die Änderungen, keine Kopie.",
          List.of(), "Trotzdem Kopie erstellen");
    }
    File ziel = Dialoge.datei(true, "Kopie speichern", name("kopie-fuer-gf"),
        Austausch.ENDUNG);
    austausch.erstelleKopie(ziel);
    Dialoge.zeige("Kopie gespeichert",
        "Die Datei " + ziel.getName() + " ist verschlüsselt gespeichert und "
            + "enthält alle OpenJVerein-Daten, aber keine Bankzugänge.",
        List.of());
  }

  /** Zeigt, erzeugt oder ändert das gemeinsame Passwort. */
  private static final class PasswortDialog extends AbstractDialog<Void>
  {
    private static final String ERKLAERUNG = "Beide Rechner brauchen dasselbe "
        + "Passwort. Gib es am besten telefonisch oder persönlich weiter, "
        + "nicht zusammen mit den Dateien. Geht es verloren, erzeugt ihr "
        + "einfach ein neues. Alte Austauschdateien lassen sich dann nicht "
        + "mehr öffnen, die Daten in OpenJVerein bleiben erhalten.";

    private final Austausch austausch;

    private PasswortDialog(Austausch austausch)
    {
      super(POSITION_CENTER);
      this.austausch = austausch;
      setTitle("Passwort für den Austausch");
      setSize(Dialoge.BREITE, Dialoge.hoehe(ERKLAERUNG) + 50);
    }

    @Override
    protected void paint(Composite parent)
    {
      SimpleContainer c = new SimpleContainer(parent);
      c.addText(ERKLAERUNG, true);
      TextInput feld = new TextInput(austausch.getPasswort());
      c.addLabelPair("Passwort", feld);
      ButtonArea b = new ButtonArea();
      b.addButton("Neu erzeugen",
          x -> feld.setValue(Tresor.neuesPasswort()), null, false,
          "view-refresh.png");
      b.addButton("Speichern", Dialoge.aktion(() -> {
        austausch.setPasswort((String) feld.getValue());
        close();
      }), null, true, "document-save.png");
      b.addButton("Abbrechen", x -> close(), null, false, "process-stop.png");
      c.addButtonArea(b);
    }

    @Override
    protected Void getData()
    {
      return null;
    }
  }
}
