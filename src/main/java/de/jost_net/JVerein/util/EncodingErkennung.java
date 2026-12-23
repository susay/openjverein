package de.jost_net.JVerein.util;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Bestimmt das Encoding einer Textdatei aus ihrem Inhalt.
 */
public class EncodingErkennung
{
  private EncodingErkennung()
  {
  }

  /**
   * Liefert UTF-8, wenn der Inhalt gültiges UTF-8 ist, sonst windows-1252. So
   * speichert Excel unter Windows CSV-Dateien.
   */
  public static String erkenne(File file) throws IOException
  {
    try
    {
      StandardCharsets.UTF_8.newDecoder()
          .decode(ByteBuffer.wrap(Files.readAllBytes(file.toPath())));
      return StandardCharsets.UTF_8.name();
    }
    catch (CharacterCodingException e)
    {
      return "windows-1252";
    }
  }
}
