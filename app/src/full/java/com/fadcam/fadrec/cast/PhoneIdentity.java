package com.fadcam.fadrec.cast;

import android.security.keystore.*;
import java.math.BigInteger;
import java.net.Socket;
import java.security.*;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.*;
import javax.net.ssl.*;
import javax.security.auth.x500.X500Principal;

final class PhoneIdentity extends X509ExtendedKeyManager {
  private static final String ALIAS = "fadcast.identity.v1";
  final byte[] pin;
  private final X509Certificate cert;
  private final PrivateKey key;
  private PhoneIdentity(KeyStore ks) throws Exception {
    cert = (X509Certificate)ks.getCertificate(ALIAS);
    key = (PrivateKey)ks.getKey(ALIAS, null);
    cert.checkValidity();
    cert.verify(cert.getPublicKey());
    pin = PairWire.digest(cert.getPublicKey().getEncoded());
  }
  static synchronized PhoneIdentity open() throws Exception {
    KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
    ks.load(null);
    if (!ks.containsAlias(ALIAS)) {
      KeyPairGenerator g = KeyPairGenerator.getInstance(
          KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
      Calendar end = Calendar.getInstance();
      end.add(Calendar.YEAR, 10);
      g.initialize(
          new KeyGenParameterSpec
              .Builder(ALIAS, KeyProperties.PURPOSE_SIGN |
                                  KeyProperties.PURPOSE_VERIFY)
              .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
              .setDigests(KeyProperties.DIGEST_SHA256)
              .setCertificateSubject(new X500Principal("CN=FadCast Phone"))
              .setCertificateSerialNumber(
                  new BigInteger(126, new SecureRandom()).setBit(0))
              .setCertificateNotAfter(end.getTime())
              .build());
      g.generateKeyPair();
    }
    return new PhoneIdentity(ks);
  }
  @Override
  public String chooseClientAlias(String[] types, Principal[] issuers,
                                  Socket s) {
    return Arrays.asList(types).contains("EC") ? ALIAS : null;
  }
  @Override
  public String[] getClientAliases(String type, Principal[] issuers) {
    return "EC".equals(type) ? new String[] {ALIAS} : null;
  }
  @Override
  public String[] getServerAliases(String t, Principal[] i) {
    return null;
  }
  @Override
  public String chooseServerAlias(String t, Principal[] i, Socket s) {
    return null;
  }
  @Override
  public X509Certificate[] getCertificateChain(String a) {
    return ALIAS.equals(a) ? new X509Certificate[] {cert} : null;
  }
  @Override
  public PrivateKey getPrivateKey(String a) {
    return ALIAS.equals(a) ? key : null;
  }
  static X509TrustManager verifier(byte[] expected) {
    return new X509TrustManager() {
      public X509Certificate[] getAcceptedIssuers() {
        return new X509Certificate[0];
      }
      public void checkClientTrusted(X509Certificate[] c, String t)
          throws CertificateException {
        throw new CertificateException();
      }
      public void checkServerTrusted(X509Certificate[] chain, String type)
          throws CertificateException {
        try {
          if (chain == null || chain.length != 1)
            throw new CertificateException();
          X509Certificate c = chain[0];
          PublicKey pub = c.getPublicKey();
          AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
          parameters.init(new ECGenParameterSpec("secp256r1"));
          var p256 = parameters.getParameterSpec(java.security.spec.ECParameterSpec.class);
          if (!(pub instanceof ECPublicKey ec) ||
              !p256.getCurve().equals(ec.getParams().getCurve()) ||
              !p256.getGenerator().equals(ec.getParams().getGenerator()) ||
              !p256.getOrder().equals(ec.getParams().getOrder()) ||
              p256.getCofactor() != ec.getParams().getCofactor() ||
              !"1.2.840.10045.4.3.2".equals(c.getSigAlgOID()) ||
              !c.getIssuerX500Principal().equals(c.getSubjectX500Principal()) ||
              !MessageDigest.isEqual(expected,
                                     PairWire.digest(pub.getEncoded())))
            throw new CertificateException();
          c.checkValidity();
          c.verify(pub);
        } catch (GeneralSecurityException e) {
          throw new CertificateException("Receiver identity mismatch", e);
        }
      }
    };
  }
}
