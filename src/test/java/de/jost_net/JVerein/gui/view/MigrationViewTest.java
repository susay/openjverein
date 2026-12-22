package de.jost_net.JVerein.gui.view;

import static de.jost_net.JVerein.io.MigrationIntegrationTest.anzahl;
import static de.jost_net.JVerein.io.MigrationIntegrationTest.createBestand;
import static de.jost_net.JVerein.io.MigrationIntegrationTest.csvDatei;
import static de.jost_net.JVerein.io.MigrationIntegrationTest.mitglied;
import static de.jost_net.JVerein.io.MigrationIntegrationTest.spalten;
import static de.jost_net.JVerein.io.MigrationIntegrationTest.zeile;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import de.jost_net.JVerein.Einstellungen;
import de.jost_net.JVerein.Einstellungen.Property;
import de.jost_net.JVerein.io.CSVConnection;
import de.jost_net.JVerein.io.InternalColumns;
import de.jost_net.JVerein.keys.Beitragsmodel;
import de.jost_net.JVerein.keys.SepaMandatIdSource;
import de.jost_net.JVerein.keys.Zahlungsweg;
import de.jost_net.JVerein.rmi.Mitglied;
import de.jost_net.JVerein.server.AbstractH2Test;
import de.jost_net.JVerein.util.TableColumnReplacer;
import de.willuhn.jameica.gui.AbstractView;
import de.willuhn.jameica.gui.GUI;
import de.willuhn.jameica.gui.StatusBar;
import de.willuhn.jameica.gui.dialogs.SimpleDialog;
import de.willuhn.jameica.gui.dialogs.YesNoDialog;
import de.willuhn.jameica.system.Application;
import de.willuhn.jameica.system.ApplicationController;
import de.willuhn.jameica.system.BackgroundTask;
import de.willuhn.util.ApplicationException;
import de.willuhn.util.ProgressMonitor;

/**
 * Characterization tests for the import flow of {@link MigrationView}
 * (doImport() and its BackgroundTask), i.e. what the user sees after a
 * migration.
 * <p>
 * The private doImport() is called via reflection and the BackgroundTask is run
 * synchronously, so these tests are bound to the current structure and should
 * be replaced by tests of an extracted import class.
 * <p>
 * Real: Migration, CSVConnection, CSVFileHelper and the H2 test database.
 * Mocked: GUI status bar and current view, the application controller and the
 * dialogs. Not covered: column assignment, file selection, SWT painting.
 */
class MigrationViewTest extends AbstractH2Test
{
  @TempDir
  Path tempDir;

  private MockedStatic<GUI> gui;

  private MockedConstruction<YesNoDialog> jaNeinDialoge;

  private MockedConstruction<SimpleDialog> hinweisDialoge;

  private StatusBar statusBar;

  private ProgressMonitor monitor;

  private BackgroundTask task;

  private Object dialogAntwort = Boolean.TRUE;

  private MigrationView view;

  @BeforeEach
  void setUp() throws Exception
  {
    Einstellungen.setEinstellung(Property.EXTERNEMITGLIEDSNUMMER, false);
    Einstellungen.setEinstellung(Property.EINTRITTSDATUMPFLICHT, false);
    Einstellungen.setEinstellung(Property.GEBURTSDATUMPFLICHT, false);
    Einstellungen.setEinstellung(Property.NICHTMITGLIEDGEBURTSDATUMPFLICHT,
        false);
    Einstellungen.setEinstellung(Property.INDIVIDUELLEBEITRAEGE, false);
    Einstellungen.setEinstellung(Property.ZAHLUNGSWEG, Zahlungsweg.ÜBERWEISUNG);
    Einstellungen.setEinstellung(Property.ZAHLUNGSRHYTMUS, 12);
    Einstellungen.setEinstellung(Property.BEITRAGSMODEL,
        Beitragsmodel.GLEICHERTERMINFUERALLE.getKey());
    Einstellungen.setEinstellung(Property.SEPAMANDATIDSOURCE,
        SepaMandatIdSource.DBID);

    monitor = mock(ProgressMonitor.class);
    statusBar = mock(StatusBar.class);
    task = null;

    gui = Mockito.mockStatic(GUI.class);
    gui.when(GUI::getStatusBar).thenReturn(statusBar);
    gui.when(GUI::getCurrentView).thenReturn(mock(AbstractView.class));

    ApplicationController controller = mock(ApplicationController.class);
    doAnswer(invocation -> {
      task = invocation.getArgument(0);
      return null;
    }).when(controller).start(any(BackgroundTask.class));
    application.when(Application::getController).thenReturn(controller);

    jaNeinDialoge = Mockito.mockConstruction(YesNoDialog.class,
        (dialog, context) -> when(dialog.open()).thenAnswer(invocation -> {
          if (dialogAntwort instanceof Exception e)
            throw e;
          return dialogAntwort;
        }));
    hinweisDialoge = Mockito.mockConstruction(SimpleDialog.class);

    view = new MigrationView();
  }

  @AfterEach
  void tearDown() throws Exception
  {
    csvConnection().closeCsvDB();
    hinweisDialoge.close();
    jaNeinDialoge.close();
    gui.close();
  }

  // ---- Helpers ----

  private CSVConnection csvConnection() throws Exception
  {
    Field field = MigrationView.class.getDeclaredField("csvConn");
    field.setAccessible(true);
    return (CSVConnection) field.get(view);
  }

  /**
   * Prepares the view as after selecting the file: every file column is
   * assigned to the internal column of the same name.
   */
  @SafeVarargs
  private void dateiGewaehlt(Map<String, String>... zeilen) throws Exception
  {
    File file = csvDatei(tempDir, zeilen);
    csvConnection().setCSVFile(file);

    TableColumnReplacer columns = new TableColumnReplacer(
        InternalColumns.getNecessaryColumns(),
        InternalColumns.getOptionalColumns());
    for (String spalte : spalten(zeilen))
    {
      columns.setColumnReplacement(spalte, spalte);
    }
    Field field = MigrationView.class.getDeclaredField("columns");
    field.setAccessible(true);
    field.set(view, columns);
  }

  private void importKlicken() throws Exception
  {
    Method doImport = MigrationView.class.getDeclaredMethod("doImport");
    doImport.setAccessible(true);
    doImport.invoke(view);
  }

  /** Runs the started BackgroundTask synchronously. */
  private void taskAusfuehren() throws Exception
  {
    assertNotNull(task, "Import wurde nicht gestartet");
    task.run(monitor);
  }

  // ---- Tests ----

  @Test
  void erfolgreicherImportWirdGemeldet() throws Exception
  {
    createBestand();
    dateiGewaehlt(zeile());

    importKlicken();
    taskAusfuehren();

    verify(statusBar).setSuccessText("Daten importiert aus migration");
    verify(monitor).setStatus(ProgressMonitor.STATUS_DONE);
    assertNull(mitglied("Otto"));
    assertNotNull(mitglied("Anna"));
  }

  @Test
  void abbruchMitRueckgabewertFalseWirdAlsErfolgGemeldet() throws Exception
  {
    createBestand();
    dateiGewaehlt(zeile("Geburtsdatum", "1980-02-01"));

    importKlicken();
    taskAusfuehren();

    // Known defect: importFile() returned false, the user still sees success
    // and the existing stock is gone.
    verify(monitor).log(contains("Unsupported Date Format 1980-02-01"));
    verify(statusBar).setSuccessText("Daten importiert aus migration");
    verify(monitor).setStatus(ProgressMonitor.STATUS_DONE);
    verify(statusBar, never()).setErrorText(anyString());
    assertEquals(0, anzahl(Mitglied.class));
  }

  @Test
  void abbruchMitExceptionWirdAlsFehlerGemeldet() throws Exception
  {
    createBestand();
    dateiGewaehlt(zeile("Staat", "Atlantis"));

    importKlicken();
    ApplicationException e = assertThrows(ApplicationException.class,
        this::taskAusfuehren);

    assertEquals("Staat nicht erkannt: Atlantis", e.getMessage());
    verify(statusBar).setErrorText("Staat nicht erkannt: Atlantis");
    verify(monitor).setStatus(ProgressMonitor.STATUS_ERROR);
    verify(statusBar, never()).setSuccessText(anyString());
    assertEquals(0, anzahl(Mitglied.class));
  }

  @Test
  void fehlerhafteDateiWirdVorDemLoeschenAbgewiesen() throws Exception
  {
    createBestand();
    dateiGewaehlt(zeile("Nachname", " Mustermann"));

    importKlicken();
    taskAusfuehren();

    verify(statusBar).setErrorText("Fehler in der Import Datei");
    verify(monitor).setStatus(ProgressMonitor.STATUS_ERROR);
    assertNotNull(mitglied("Otto"));
  }

  @Test
  void neinInDerSicherheitsabfrageStartetKeinenImport() throws Exception
  {
    dialogAntwort = Boolean.FALSE;
    createBestand();
    dateiGewaehlt(zeile());

    importKlicken();

    assertNull(task);
    assertNotNull(mitglied("Otto"));
  }

  @Test
  void exceptionInDerSicherheitsabfrageStartetImport() throws Exception
  {
    // Not reachable via ESC or closing the window: YesNoDialog treats both as
    // "no" without an exception. Only an unexpected error in the dialog takes
    // this path.
    dialogAntwort = new RuntimeException("Dialogfehler");
    createBestand();
    dateiGewaehlt(zeile());

    importKlicken();
    taskAusfuehren();

    assertNull(mitglied("Otto"));
    assertNotNull(mitglied("Anna"));
  }

  @Test
  void fehlendePflichtspalteZeigtHinweisUndStartetKeinenImport()
      throws Exception
  {
    createBestand();
    Map<String, String> ohneNachname = zeile();
    ohneNachname.remove("Nachname");
    dateiGewaehlt(ohneNachname);

    importKlicken();

    assertEquals(1, hinweisDialoge.constructed().size());
    verify(hinweisDialoge.constructed().get(0))
        .setText("Es wurden nicht alle Pflichtfelder (rot) festgelegt");
    assertEquals(0, jaNeinDialoge.constructed().size());
    assertNull(task);
    assertNotNull(mitglied("Otto"));
  }
}
