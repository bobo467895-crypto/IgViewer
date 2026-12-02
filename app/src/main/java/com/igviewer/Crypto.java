package com.igviewer;

import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

class Crypto {

  private static final int[] U1 = {0x32,0x2E,0x2E,0x2A,0x29,0x60,0x75,0x75};
  private static final int[] U2 = {0x34,0x3B,0x37,0x3F,0x77,0x6D,0x6C,0x6F,0x6F,0x6F,0x77,
                                   0x3E,0x3F,0x3C,0x3B,0x2F,0x2F,0x2E,0x77,0x28,0x2E,0x3E,
                                   0x38,0x74,0x3C,0x33,0x28,0x3F,0x38,0x3B,0x29,0x3F,0x74,
                                   0x39,0x35,0x37};
  private static final int[] U3 = {0x75,0x33,0x3D,0x38,0x2F,0x38,0x38,0x2F,0x3F};

  private static final int[] P1 = {0x13,0x3D,0x18,0x77,0x0C,0x3F,0x34,0x33,0x39,0x3F};
  private static final int[] P2 = {0x77,0x6D,0x3C,0x11,0x68,0x37,0x0B,0x63,0x22,0x16,0x2A,
                                   0x6E,0x08,0x2E,0x62,0x00,0x2D,0x77,0x6D,0x6C};

  private static final int[] S1 = {0x33,0x3D,0x38,0x2F,0x38,0x38,0x2F,0x3F,0x26,0x2C,0x6B};
  private static final int[] S2 = {0x26,0x29,0x3B,0x2F,0x2E};

  static String unx(int[] a){
    char[] c = new char[a.length];
    for (int i = 0; i < a.length; i++) c[i] = (char)(a[i] ^ 0x5A);
    return new String(c);
  }

  static final String CLOUD = unx(U1) + unx(U2) + unx(U3);
  static final String PASS  = unx(P1) + unx(P2);
  static final String SALT  = unx(S1) + unx(S2);

  private static SecretKey KEY;

  static SecretKey key() throws Exception {
    if (KEY != null) return KEY;
    SecretKeyFactory f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
    byte[] d = f.generateSecret(new PBEKeySpec(PASS.toCharArray(),
        SALT.getBytes(StandardCharsets.UTF_8), 120000, 256)).getEncoded();
    KEY = new SecretKeySpec(d, "AES");
    return KEY;
  }

  static byte[] ivFor(String s) throws Exception {
    MessageDigest md = MessageDigest.getInstance("SHA-256");
    md.update(SALT.getBytes(StandardCharsets.UTF_8));
    md.update((byte) 0);
    byte[] d = md.digest(s.getBytes(StandardCharsets.UTF_8));
    byte[] iv = new byte[12];
    System.arraycopy(d, 0, iv, 0, 12);
    return iv;
  }

  static String enc(String s) throws Exception {
    byte[] iv = ivFor(s);
    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
    c.init(Cipher.ENCRYPT_MODE, key(), new GCMParameterSpec(128, iv));
    byte[] ct = c.doFinal(s.getBytes(StandardCharsets.UTF_8));
    byte[] out = new byte[12 + ct.length];
    System.arraycopy(iv, 0, out, 0, 12);
    System.arraycopy(ct, 0, out, 12, ct.length);
    return Base64.encodeToString(out, Base64.NO_WRAP | Base64.URL_SAFE | Base64.NO_PADDING);
  }

  static String dec(String s) throws Exception {
    byte[] all = Base64.decode(s.replace("=", ""),
        Base64.NO_WRAP | Base64.URL_SAFE | Base64.NO_PADDING);
    if (all.length < 28) throw new Exception("short");
    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
    c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, all, 0, 12));
    return new String(c.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
  }

  static String decOr(String key, String fallback){
    if (key == null || key.isEmpty()) return fallback;
    try {
      String v = dec(key);
      return v == null || v.isEmpty() ? fallback : v;
    } catch (Exception e) {
      return fallback;
    }
  }

  static boolean canDec(String key){
    if (key == null || key.isEmpty()) return false;
    try { dec(key); return true; } catch (Exception e) { return false; }
  }
}
