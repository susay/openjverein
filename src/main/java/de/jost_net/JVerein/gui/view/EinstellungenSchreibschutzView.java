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
package de.jost_net.JVerein.gui.view;

import java.util.EnumMap;
import java.util.Map;

import de.jost_net.JVerein.gui.parts.ButtonAreaRtoL;
import de.jost_net.JVerein.gui.parts.SaveButton;
import de.jost_net.JVerein.keys.Schreibrecht;
import de.willuhn.jameica.gui.AbstractView;
import de.willuhn.jameica.gui.GUI;
import de.willuhn.jameica.gui.input.CheckboxInput;
import de.willuhn.jameica.gui.util.LabelGroup;

/**
 * Schreibrechte dieser Installation. Wird lokal gespeichert, nicht in der
 * Datenbank.
 */
public class EinstellungenSchreibschutzView extends AbstractView
{

  @Override
  public void bind() throws Exception
  {
    GUI.getView().setTitle("Einstellungen Schreibschutz");

    LabelGroup group = new LabelGroup(getParent(),
        "Diese Installation darf ändern");
    Map<Schreibrecht, CheckboxInput> inputs = new EnumMap<>(Schreibrecht.class);
    for (Schreibrecht recht : Schreibrecht.values())
    {
      CheckboxInput input = new CheckboxInput(recht.isErlaubt());
      inputs.put(recht, input);
      group.addLabelPair(recht.getText(), input);
    }
    group.addText("Gilt nur für diese Installation, nicht für andere Rechner "
        + "mit derselben Datenbank. Wer Mitgliederdaten ändern darf, kann beim "
        + "Anlegen neuer Mitglieder auch Bankverbindung und Beiträge "
        + "eintragen. Das ist ein Schutz vor versehentlichen Änderungen, kein "
        + "Zugriffsschutz.", true);

    ButtonAreaRtoL buttons = new ButtonAreaRtoL();
    buttons.addButton(new SaveButton(context -> {
      inputs.forEach(
          (recht, input) -> recht.setErlaubt((Boolean) input.getValue()));
      GUI.getStatusBar().setSuccessText("Einstellungen gespeichert");
    }));
    buttons.paint(getParent());
  }
}
