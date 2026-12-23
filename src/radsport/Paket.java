package radsport;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import de.willuhn.util.ApplicationException;

/**
 * Inhalt einer Austauschdatei: benannte Textteile. Wird nur im Arbeitsspeicher
 * gepackt und entpackt, unverschlüsselt kommt nichts auf die Festplatte.
 */
final class Paket
{
  static final String TYP = "typ";

  static final String KOPIE = "kopie";

  static final String AENDERUNGEN = "aenderungen";

  static final String INHALT = "inhalt";

  private final Map<String, String> teile = new LinkedHashMap<>();

  Paket set(String name, String wert)
  {
    teile.put(name, wert);
    return this;
  }

  String get(String name)
  {
    return teile.getOrDefault(name, "");
  }

  byte[] speichere(String passwort) throws Exception
  {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ZipOutputStream zip = new ZipOutputStream(bytes))
    {
      for (Map.Entry<String, String> teil : teile.entrySet())
      {
        zip.putNextEntry(new ZipEntry(teil.getKey() + ".txt"));
        zip.write(teil.getValue().getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
      }
    }
    return Tresor.verschluessele(bytes.toByteArray(), passwort);
  }

  static Paket lade(byte[] datei, String passwort)
      throws ApplicationException, IOException
  {
    Paket paket = new Paket();
    try (ZipInputStream zip = new ZipInputStream(
        new ByteArrayInputStream(Tresor.entschluessele(datei, passwort))))
    {
      for (ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry())
      {
        paket.set(e.getName().replaceFirst("\\.txt$", ""),
            new String(zip.readAllBytes(), StandardCharsets.UTF_8));
      }
    }
    return paket;
  }
}
