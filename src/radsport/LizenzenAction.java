package radsport;

import de.willuhn.jameica.gui.Action;
import de.willuhn.jameica.gui.GUI;

/** Öffnet die Lizenzübersicht. */
public class LizenzenAction implements Action
{
  @Override
  public void handleAction(Object context)
  {
    GUI.startView(LizenzenView.class, null);
  }
}
