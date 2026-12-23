package radsport;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Locale;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

import de.willuhn.util.ApplicationException;

/**
 * Verschlüsselt Austauschdateien mit AES-256-GCM, der Schlüssel entsteht mit
 * PBKDF2-HMAC-SHA256 aus dem Passwort. Beides bringt Java selbst mit. GCM
 * erkennt auch, wenn eine Datei verändert wurde.
 *
 * Aufbau: Kennung (9 Byte), Salz (16), Nonce (12), verschlüsselter Inhalt.
 */
final class Tresor
{
  private static final byte[] KENNUNG = "RADSPORT1"
      .getBytes(StandardCharsets.US_ASCII);

  private static final int SALZ = 16;

  private static final int NONCE = 12;

  private static final int KOPF = KENNUNG.length + SALZ + NONCE;

  private static final int RUNDEN = 600_000;

  /** Ohne leicht verwechselbare Zeichen (0/O, 1/I). */
  private static final String ZEICHEN = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

  private static final int LAENGE = 24;

  private Tresor()
  {
  }

  /** Neues Zufallspasswort mit 120 Bit, z.B. ABCD-EFGH-... */
  static String neuesPasswort()
  {
    SecureRandom zufall = new SecureRandom();
    StringBuilder s = new StringBuilder();
    for (int i = 0; i < LAENGE; i++)
    {
      if (i > 0 && i % 4 == 0)
      {
        s.append('-');
      }
      s.append(ZEICHEN.charAt(zufall.nextInt(ZEICHEN.length())));
    }
    return s.toString();
  }

  /**
   * Bringt ein abgetipptes Passwort in die einheitliche Form. Eigene, kürzere
   * Passwörter werden abgelehnt, weil die Dateien in einer Cloud liegen können.
   */
  static String normalisiere(String eingabe) throws ApplicationException
  {
    String roh = eingabe == null ? ""
        : eingabe.toUpperCase(Locale.ROOT).replaceAll("[\\s-]", "");
    if (roh.length() != LAENGE
        || !roh.chars().allMatch(c -> ZEICHEN.indexOf(c) >= 0))
    {
      throw new ApplicationException("Das Passwort muss aus 24 Zeichen "
          + "bestehen, so wie das Programm es erzeugt hat. Die Zeichen 0, O, 1 "
          + "und I kommen darin nicht vor.");
    }
    return roh.replaceAll("(.{4})(?!$)", "$1-");
  }

  static byte[] verschluessele(byte[] daten, String passwort)
      throws GeneralSecurityException
  {
    byte[] zufall = new byte[SALZ + NONCE];
    new SecureRandom().nextBytes(zufall);
    byte[] kopf = ByteBuffer.allocate(KOPF).put(KENNUNG).put(zufall).array();
    byte[] inhalt = cipher(Cipher.ENCRYPT_MODE, kopf, passwort).doFinal(daten);
    return ByteBuffer.allocate(KOPF + inhalt.length).put(kopf).put(inhalt)
        .array();
  }

  static byte[] entschluessele(byte[] datei, String passwort)
      throws ApplicationException
  {
    if (datei.length < KOPF || !Arrays.equals(KENNUNG,
        Arrays.copyOf(datei, KENNUNG.length)))
    {
      throw new ApplicationException("Das ist keine Austauschdatei.");
    }
    try
    {
      return cipher(Cipher.DECRYPT_MODE, Arrays.copyOf(datei, KOPF), passwort)
          .doFinal(datei, KOPF, datei.length - KOPF);
    }
    catch (AEADBadTagException e)
    {
      throw new ApplicationException("Die Datei lässt sich nicht öffnen. "
          + "Entweder ist auf den beiden Rechnern nicht dasselbe Passwort "
          + "hinterlegt, oder die Datei ist beschädigt.", e);
    }
    catch (GeneralSecurityException e)
    {
      throw new ApplicationException("Die Datei ist beschädigt.", e);
    }
  }

  private static Cipher cipher(int modus, byte[] kopf, String passwort)
      throws GeneralSecurityException
  {
    byte[] salz = Arrays.copyOfRange(kopf, KENNUNG.length,
        KENNUNG.length + SALZ);
    SecretKey schluessel = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        .generateSecret(
            new PBEKeySpec(passwort.toCharArray(), salz, RUNDEN, 256));
    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
    c.init(modus, new SecretKeySpec(schluessel.getEncoded(), "AES"),
        new GCMParameterSpec(128, kopf, KENNUNG.length + SALZ, NONCE));
    c.updateAAD(kopf);
    return c;
  }
}
