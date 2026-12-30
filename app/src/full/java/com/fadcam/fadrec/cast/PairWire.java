package com.fadcam.fadrec.cast;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

final class PairWire {
  final byte[] context;
  PairWire(byte[] ticket, byte[] phone, byte[] mac, byte[] attempt)
      throws IOException {
    if (ticket.length != 16 || phone.length != 32 || mac.length != 32 ||
        attempt.length != 32)
      throw new IOException("Bad context");
    context = lp(text("fadcast/1"), ticket, phone, mac, text("phone"),
                 text("mac"), attempt);
  }
  static byte[] text(String s) { return s.getBytes(StandardCharsets.UTF_8); }
  static byte[] lp(byte[]... fields) throws IOException {
    var bytes = new ByteArrayOutputStream();
    var out = new DataOutputStream(bytes);
    for (byte[] f : fields) {
      out.writeInt(f.length);
      out.write(f);
    }
    return bytes.toByteArray();
  }
  static byte[] digest(byte[] b) throws GeneralSecurityException {
    return MessageDigest.getInstance("SHA-256").digest(b);
  }
  byte[] commit(String role, byte[] random) throws Exception {
    return digest(lp(context, text(role), random));
  }
  String digits(byte[] key, byte[] phone, byte[] mac) throws Exception {
    if (key.length != 32 || phone.length != 32 || mac.length != 32)
      throw new IOException("Missing binding");
    Mac h = Mac.getInstance("HmacSHA256");
    h.init(new SecretKeySpec(key, "HmacSHA256"));
    byte[] tag = h.doFinal(lp(context, phone, mac));
    int x = 0;
    for (int i = 0; i < 8; i++)
      x = (x * 256 + (tag[i] & 255)) % 1000000;
    return String.format(Locale.ROOT, "%06d", x);
  }
  static byte[] random(int n) {
    byte[] b = new byte[n];
    new SecureRandom().nextBytes(b);
    return b;
  }
  static String hex(byte[] b) {
    final char[] d = "0123456789abcdef".toCharArray(),
                 out = new char[b.length * 2];
    int i = 0;
    for (byte v : b) {
      out[i++] = d[(v & 255) >> 4];
      out[i++] = d[v & 15];
    }
    return new String(out);
  }
  static byte[] unhex(String h, int n) throws IOException {
    if (h.length() != n * 2 || !h.matches("[0-9a-f]+"))
      throw new IOException("Invalid bytes");
    byte[] b = new byte[n];
    for (int i = 0; i < n; i++)
      b[i] = (byte)Integer.parseInt(h.substring(2 * i, 2 * i + 2), 16);
    return b;
  }
}
