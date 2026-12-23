package radsport;

import de.willuhn.jameica.gui.Action;
import de.willuhn.jameica.gui.GUI;

/** Öffnet die LSB-Meldung. */
public class LsbAction implements Action
{
  @Override
  public void handleAction(Object context)
  {
    GUI.startView(LsbView.class, null);
  }
}
