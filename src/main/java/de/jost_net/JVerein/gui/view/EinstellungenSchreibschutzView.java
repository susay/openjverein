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

import de.jost_net.JVerein.gui.parts.ButtonAreaRtoL;
import de.jost_net.JVerein.gui.parts.SaveButton;
import de.jost_net.JVerein.keys.Schreibschutz;
import de.willuhn.jameica.gui.AbstractView;
import de.willuhn.jameica.gui.GUI;
import de.willuhn.jameica.gui.input.SelectInput;
import de.willuhn.jameica.gui.util.LabelGroup;

/**
 * Schreibschutz dieser Installation. Wird lokal gespeichert, nicht in der
 * Datenbank.
 */
public class EinstellungenSchreibschutzView extends AbstractView
{

  @Override
  public void bind() throws Exception
  {
    GUI.getView().setTitle("Einstellungen Schreibschutz");

    LabelGroup group = new LabelGroup(getParent(), "Schreibschutz");
    SelectInput stufe = new SelectInput(Schreibschutz.values(),
        Schreibschutz.aktuell());
    group.addLabelPair("Auf diesem Rechner", stufe);
    for (Schreibschutz s : Schreibschutz.values())
    {
      group.addText(s + ": " + s.getBeschreibung(), true);
    }
    group.addText("Der Schutz verhindert Versehen. Wer am Rechner sitzt, kann "
        + "ihn hier ausschalten.", true);

    ButtonAreaRtoL buttons = new ButtonAreaRtoL();
    buttons.addButton(new SaveButton(context -> {
      ((Schreibschutz) stufe.getValue()).speichere();
      GUI.getStatusBar().setSuccessText("Einstellungen gespeichert");
    }));
    buttons.paint(getParent());
  }
}
