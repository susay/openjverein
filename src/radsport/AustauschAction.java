package radsport;

import de.willuhn.jameica.gui.Action;
import de.willuhn.jameica.gui.GUI;

/** Öffnet den Datenaustausch. */
public class AustauschAction implements Action
{
  @Override
  public void handleAction(Object context)
  {
    GUI.startView(AustauschView.class, null);
  }
}
