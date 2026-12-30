package com.fadcam.fadrec.cast;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * No ticket on disk or wire. Separate labels for both roles, completion and
 * rotation.
 */
final class ResumeProof {
  static final String SCREEN_LABEL = "EXPORTER-FadCast-Screen-Resume-v1";
  static final String LABEL = "EXPORTER-FadCast-Resume-v1";
  static byte[] transcript(String sid, int old, int next, byte[] phone,
                           byte[] mac, byte[] fresh, byte[] a, byte[] b,
                           boolean paused, int phoneSeen, int macSeen)
      throws Exception {
    if (next != old + 1 || old < 1 || phone.length != 32 || mac.length != 32 ||
        fresh.length != 32 || a.length != 32 || b.length != 32 ||
        phoneSeen < 0 || macSeen < 0)
      throw new java.io.IOException();
    return PairWire.lp(PairWire.text("fadcast/fixture-resume/1"),
                       PairWire.unhex(sid, 16), nums(old, next), phone, mac,
                       fresh, a, b, new byte[] {(byte)(paused ? 1 : 0)},
                       nums(phoneSeen, macSeen));
  }
  private static byte[] nums(int a, int b) {
    return ByteBuffer.allocate(8).putInt(a).putInt(b).array();
  }
  static byte[] proof(byte[] key, byte[] ctx, String role) throws Exception {
    if (key == null || key.length != 32)
      throw new java.io.IOException();
    Mac h = Mac.getInstance("HmacSHA256");
    h.init(new SecretKeySpec(key, "HmacSHA256"));
    return h.doFinal(PairWire.lp(PairWire.text(role), ctx));
  }
  static boolean verify(byte[] k, byte[] ctx, String r, String v)
      throws Exception {
    return MessageDigest.isEqual(proof(k, ctx, r), PairWire.unhex(v, 32));
  }
  static String cid(byte[] fresh) throws Exception {
    return PairWire.hex(java.util.Arrays.copyOf(
        PairWire.digest(PairWire.lp(PairWire.text("resume-cid"), fresh)), 16));
  }
}
