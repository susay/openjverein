package de.jost_net.JVerein.io;

import java.util.List;

import de.willuhn.util.ApplicationException;

/** Die Prüfung der Importdatei hat Fehler gefunden, es wurde nichts gespeichert. */
public class ImportPruefungException extends ApplicationException
{
  private static final long serialVersionUID = 1L;

  private final transient List<ImportMeldung> meldungen;

  ImportPruefungException(List<ImportMeldung> meldungen)
  {
    super(text(meldungen));
    this.meldungen = meldungen;
  }

  private static String text(List<ImportMeldung> meldungen)
  {
    List<ImportMeldung> fehler = meldungen.stream()
        .filter(ImportMeldung::fehler).toList();
    return "Import abgebrochen, nichts gespeichert. "
        + (fehler.size() == 1 ? "1 Fehler: "
            : fehler.size() + " Fehler, der erste: ")
        + fehler.get(0);
  }

  public List<ImportMeldung> getMeldungen()
  {
    return meldungen;
  }
}
