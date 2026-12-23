/**********************************************************************
 * This program is free software: you can redistribute it and/or modify it under the terms of the
 * GNU General Public License as published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 *  This program is distributed in the hope that it will be useful,  but WITHOUT ANY WARRANTY; without
 *  even the implied warranty of  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See
 *  the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with this program.  If not,
 * see <http://www.gnu.org/licenses/>.
 *
 **********************************************************************/
package de.jost_net.JVerein.gui.dialogs;

import java.math.BigDecimal;
import java.rmi.RemoteException;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Composite;

import de.jost_net.JVerein.Einstellungen;
import de.jost_net.JVerein.Einstellungen.Property;
import de.jost_net.JVerein.gui.input.BigDecimalInput;
import de.jost_net.JVerein.keys.ArtBeitragsart;
import de.jost_net.JVerein.keys.Beitragsmodel;
import de.jost_net.JVerein.rmi.Beitragsgruppe;
import de.willuhn.jameica.gui.dialogs.AbstractDialog;
import de.willuhn.jameica.gui.input.LabelInput;
import de.willuhn.jameica.gui.parts.ButtonArea;
import de.willuhn.jameica.gui.util.Color;
import de.willuhn.jameica.gui.util.LabelGroup;
import de.willuhn.jameica.gui.util.ScrolledContainer;
import de.willuhn.jameica.gui.util.SimpleContainer;
import de.willuhn.jameica.system.OperationCanceledException;
import de.willuhn.logging.Logger;
import de.willuhn.util.ApplicationException;

/**
 * Zeigt die Beitragsgruppen, die in einer Importdatei stehen, aber noch nicht
 * vorhanden sind, und fragt die Beiträge dazu ab. Die Beiträge werden in die
 * übergebenen Beitragsgruppen eingetragen, gespeichert wird hier nichts.
 */
public class BeitragsgruppenAnlegenDialog extends AbstractDialog<Boolean>
{
  private static final int WINDOW_WIDTH = 520;

  /** Ab dieser Anzahl bekommt der Dialog eine feste Höhe und rollt. */
  private static final int MAX_FELDER = 8;

  private final List<NeueGruppe> gruppen;

  private final List<Betragsfeld> felder = new ArrayList<>();

  private final Beitragsmodel model;

  private LabelInput fehler;

  private boolean anlegen = false;

  private final boolean rollen;

  public BeitragsgruppenAnlegenDialog(List<NeueGruppe> gruppen)
      throws RemoteException
  {
    super(POSITION_CENTER);
    this.gruppen = gruppen;
    this.model = Beitragsmodel.getByKey(
        (Integer) Einstellungen.getEinstellung(Property.BEITRAGSMODEL));
    this.rollen = gruppen.size()
        * (model == Beitragsmodel.FLEXIBEL ? 4 : 1) > MAX_FELDER;
    setTitle("Beitragsgruppen fehlen");
    setSize(WINDOW_WIDTH, rollen ? 600 : SWT.DEFAULT);
  }

  @Override
  protected void paint(Composite parent) throws Exception
  {
    SimpleContainer kopf = new SimpleContainer(parent);
    kopf.addText("Diese Beitragsgruppen stehen in der Datei, sind aber noch "
        + "nicht vorhanden. Mit den Beiträgen werden sie beim Import "
        + "angelegt.\n\nBitte die Schreibweise prüfen. Bei einem Tippfehler "
        + "den Import abbrechen und die Datei korrigieren.", true);

    Composite liste = rollen ? new ScrolledContainer(parent).getComposite()
        : parent;
    for (NeueGruppe neu : gruppen)
    {
      paintGruppe(liste, neu.gruppe(), neu.zeilen());
    }

    SimpleContainer fuss = new SimpleContainer(parent);
    fehler = new LabelInput("");
    fehler.setColor(Color.ERROR);
    fuss.addInput(fehler);

    ButtonArea buttons = new ButtonArea();
    buttons.addButton("Anlegen und importieren", context -> {
      if (uebernehmen())
      {
        anlegen = true;
        close();
      }
    }, null, false, "ok.png");
    buttons.addButton("Import abbrechen", context -> {
      throw new OperationCanceledException();
    }, null, false, "process-stop.png");
    fuss.addButtonArea(buttons);

    if (!rollen)
    {
      // Der umbrochene Hinweistext zählt sonst nicht zur Höhe
      getShell()
          .setMinimumSize(getShell().computeSize(WINDOW_WIDTH, SWT.DEFAULT));
    }
  }

  private void paintGruppe(Composite parent, Beitragsgruppe bg, int zeilen)
      throws RemoteException
  {
    String titel = bg.getBezeichnung() + " ("
        + (zeilen == 1 ? "1 Zeile" : zeilen + " Zeilen") + ")";
    if (bg.getBeitragsArt() == ArtBeitragsart.FAMILIE_ANGEHOERIGER)
    {
      titel += ", " + ArtBeitragsart.FAMILIE_ANGEHOERIGER.getText();
    }
    LabelGroup group = new LabelGroup(parent, titel);
    if (model == Beitragsmodel.FLEXIBEL)
    {
      addFeld(group, bg, "Betrag monatlich", bg::setBetragMonatlich);
      addFeld(group, bg, "Betrag vierteljährlich",
          bg::setBetragVierteljaehrlich);
      addFeld(group, bg, "Betrag halbjährlich", bg::setBetragHalbjaehrlich);
      addFeld(group, bg, "Betrag jährlich", bg::setBetragJaehrlich);
    }
    else
    {
      addFeld(group, bg, "Betrag", bg::setBetrag);
    }
  }

  private void addFeld(LabelGroup group, Beitragsgruppe bg, String name,
      BetragSetter ziel) throws RemoteException
  {
    BigDecimalInput input = new BigDecimalInput(Einstellungen.BIGDECIMALFORMAT);
    input.setMandatory(true);
    group.addLabelPair(name, input);
    felder.add(new Betragsfeld(bg.getBezeichnung() + ", " + name, input, ziel));
  }

  /** Prüft die Eingaben und trägt sie in die Beitragsgruppen ein. */
  private boolean uebernehmen() throws ApplicationException
  {
    try
    {
      for (Betragsfeld feld : felder)
      {
        BigDecimal betrag = (BigDecimal) feld.input.getValue();
        if (betrag == null || betrag.signum() < 0)
        {
          fehler.setValue("Bitte einen gültigen Beitrag eingeben: " + feld.name);
          feld.input.focus();
          return false;
        }
        feld.ziel.set(betrag);
      }
      return true;
    }
    catch (RemoteException e)
    {
      Logger.error("Fehler beim Übernehmen der Beiträge", e);
      throw new ApplicationException("Fehler beim Übernehmen der Beiträge", e);
    }
  }

  /**
   * @return true, wenn die Beitragsgruppen angelegt werden sollen
   */
  @Override
  protected Boolean getData()
  {
    return anlegen;
  }

  /**
   * Eine neue, noch nicht gespeicherte Beitragsgruppe und die Anzahl der Zeilen
   * in der Datei, die sie verwenden.
   */
  public record NeueGruppe(Beitragsgruppe gruppe, int zeilen)
  {
  }

  private interface BetragSetter
  {
    void set(BigDecimal betrag) throws RemoteException;
  }

  private static class Betragsfeld
  {
    private final String name;

    private final BigDecimalInput input;

    private final BetragSetter ziel;

    private Betragsfeld(String name, BigDecimalInput input, BetragSetter ziel)
    {
      this.name = name;
      this.input = input;
      this.ziel = ziel;
    }
  }
}
