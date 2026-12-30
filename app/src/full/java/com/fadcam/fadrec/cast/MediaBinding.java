package com.fadcam.fadrec.cast;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.Set;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Stateless preparation/verification only. This cannot open a video source. */
final class MediaBinding {
  static final String LABEL = "EXPORTER-FadCast-Media-v1";
  private final byte[] digest;
  MediaBinding(byte[] session, long epoch, byte[] phone, byte[] mac,
               byte[] offer, byte[] answer, byte[] phoneFingerprint,
               byte[] macFingerprint, String phoneUfrag, String macUfrag,
               String profile, boolean screenshots) throws Exception {
    if (session.length != 16 || epoch < 1 || phone.length != 32 ||
        mac.length != 32 || phoneFingerprint.length != 32 ||
        macFingerprint.length != 32 || offer.length == 0 ||
        answer.length == 0 || offer.length > 240 * 1024 ||
        answer.length > 240 * 1024 || !validUfrag(phoneUfrag) ||
        !validUfrag(macUfrag) ||
        !(profile.equals("auto") || profile.equals("720p30") ||
          profile.equals("1080p30") || profile.equals("720p15")))
      throw new IOException("Bad media context");
    digest = PairWire.digest(PairWire.lp(
        PairWire.text("fadcast/media/1"), session,
        ByteBuffer.allocate(8).putLong(epoch).array(), phone, mac,
        PairWire.digest(offer), PairWire.digest(answer), phoneFingerprint,
        macFingerprint, PairWire.text(phoneUfrag), PairWire.text(macUfrag),
        PairWire.text("system-picker"), PairWire.text(profile),
        new byte[] {0, 0, 0, (byte)(screenshots ? 1 : 0)}));
  }
  private static boolean validUfrag(String s) {
    return s.matches("[A-Za-z0-9+/]{4,256}");
  }
  byte[] digest() { return digest.clone(); }
  byte[] proof(byte[] exporter, boolean fromPhone) throws Exception {
    if (exporter.length != 32)
      throw new IOException("Exporter unavailable");
    Mac h = Mac.getInstance("HmacSHA256");
    h.init(new SecretKeySpec(exporter, "HmacSHA256"));
    return h.doFinal(
        PairWire.lp(PairWire.text(fromPhone ? "phone" : "mac"), digest));
  }
  boolean verify(byte[] exporter, boolean fromPhone, byte[] receivedDigest,
                 byte[] receivedProof) throws Exception {
    return MessageDigest.isEqual(digest, receivedDigest) &&
        MessageDigest.isEqual(proof(exporter, fromPhone), receivedProof);
  }
}
