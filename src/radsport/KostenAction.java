package radsport;

import de.willuhn.jameica.gui.Action;
import de.willuhn.jameica.gui.GUI;

/** Öffnet die Lizenzkosten. */
public class KostenAction implements Action
{
  @Override
  public void handleAction(Object context)
  {
    GUI.startView(KostenView.class, null);
  }
}
